package com.agenthub.knowledge.service;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.storage.FileStorage;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import com.agenthub.knowledge.agent.OcrClient;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 本地文本提取：支持 txt / md / docx / pdf。
 *
 * <p>PDF 优先通过 PDFBox 抽取文本层；扫描件（纯图片）文本层过稀时，自动回退到智能面 OCR，
 * 用户显式勾选强制 OCR 时同样走该链路。其余格式（如 pptx、xlsx）本地暂不支持，返回 {@code 30011}。</p>
 */
@Component
public class TextExtractor {

    private static final Logger log = LoggerFactory.getLogger(TextExtractor.class);

    private static final Pattern DOCX_PARAGRAPH = Pattern.compile("<w:p[ >].*?</w:p>", Pattern.DOTALL);
    private static final Pattern DOCX_TEXT = Pattern.compile("<w:t[^>]*>(.*?)</w:t>", Pattern.DOTALL);
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("(?m)^#{1,6}\\s+(.+)$");

    private final FileStorage fileStorage;
    private final AppProperties properties;
    private final ObjectProvider<OcrClient> ocrClientProvider;

    public TextExtractor(FileStorage fileStorage,
                         AppProperties properties,
                         ObjectProvider<OcrClient> ocrClientProvider) {
        this.fileStorage = fileStorage;
        this.properties = properties;
        this.ocrClientProvider = ocrClientProvider;
    }

    /**
     * @param progress 扫描件 OCR 的页级进度回调，可为空
     * @return 正文与解析元信息；空内容抛 {@code 30011}
     */
    public ExtractResult extract(Document document, OcrClient.PageProgress progress) {
        String ext = document.getExt() == null ? "" : document.getExt().toLowerCase();
        ExtractResult result = switch (ext) {
            case "pdf" -> readPdf(document, progress);
            case "txt", "md" -> new ExtractResult(readPlain(document), 0, 0, false, false);
            case "docx" -> new ExtractResult(readDocx(document), 0, 0, false, false);
            default -> throw new BusinessException(ErrorCode.DOC_PARSE_FAILED,
                    "当前环境暂不支持 " + ext.toUpperCase() + " 解析，请上传 pdf / docx / md / txt，或接入智能面后重试");
        };
        String normalized = result.text().replace("\r\n", "\n").replace("\uFEFF", "").trim();
        if (normalized.isEmpty()) {
            throw new BusinessException(ErrorCode.DOC_EMPTY);
        }
        return new ExtractResult(normalized, result.pageCount(), result.processedPages(),
                result.ocrUsed(), result.truncated());
    }

    /**
     * 解析结果：{@code pageCount} 为 PDF 总页数，{@code processedPages} 为实际处理页数，
     * {@code truncated} 表示因智能面页数上限只处理了前若干页。
     */
    public record ExtractResult(String text, int pageCount, int processedPages,
                                boolean ocrUsed, boolean truncated) {
    }

    /** 文档标题路径：Markdown 取首个标题，其余留空 */
    public String headingPath(Document document, String text) {
        if (!"md".equalsIgnoreCase(document.getExt())) {
            return "";
        }
        Matcher matcher = MARKDOWN_HEADING.matcher(text);
        return matcher.find() ? matcher.group(1).trim() : "";
    }

    private String readPlain(Document document) {
        try (InputStream in = fileStorage.open(document.getStoragePath())) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "文件读取失败");
        }
    }

    /**
     * PDF 文本层抽取：按位置排序保证阅读顺序；扫描件没有文本层时按字符密度自动回退 OCR。
     *
     * @return 抽取到的正文，可能为空串，由调用方判空
     */
    private ExtractResult readPdf(Document document, OcrClient.PageProgress progress) {
        PdfLayer layer = readPdfLayer(document);
        long effective = layer.text().chars().filter(ch -> !Character.isWhitespace(ch)).count();
        int pages = Math.max(1, layer.pageCount());
        int minChars = Math.max(1, properties.agent().ocrMinTextChars());
        boolean forced = document.getOcrFlag() != null && document.getOcrFlag() == 1;
        boolean sparse = effective < (long) pages * minChars;
        if (!forced && !sparse) {
            return new ExtractResult(layer.text(), layer.pageCount(), layer.pageCount(), false, false);
        }

        OcrClient ocrClient = ocrClientProvider.getIfAvailable();
        if (ocrClient == null) {
            if (forced) {
                throw new BusinessException(ErrorCode.DOC_PARSE_FAILED,
                        "扫描件 OCR 未启用，请开启 agenthub.agent.ocr-enabled 后重试");
            }
            return new ExtractResult(layer.text(), layer.pageCount(), layer.pageCount(), false, false);
        }
        try {
            OcrClient.OcrResult result = ocrClient.extractPdf(
                    readBytes(document), document.getName(), null, null, progress);
            String ocrText = result.text() == null ? "" : result.text();
            log.info("PDF 扫描件 OCR docId={} pages={} processed={} ocrPages={} chars={} truncated={} forced={}",
                    document.getId(), result.pageCount(), result.processedPages(), result.ocrPages(),
                    result.textChars(), result.truncated(), forced);
            if (!ocrText.isBlank()) {
                return new ExtractResult(ocrText, result.pageCount(), result.processedPages(),
                        true, result.truncated());
            }
        } catch (IngestCancelledException ex) {
            // 用户在 OCR 过程中取消/删除文档：直接向上传播，不能当作解析失败
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("PDF 扫描件 OCR 失败 docId={} forced={}: {}",
                    document.getId(), forced, ex.getMessage());
            if (forced || layer.text().isBlank()) {
                throw new BusinessException(ErrorCode.DOC_PARSE_FAILED,
                        "扫描件 OCR 失败：" + ex.getMessage());
            }
        }
        return new ExtractResult(layer.text(), layer.pageCount(), layer.pageCount(), false, false);
    }

    private PdfLayer readPdfLayer(Document document) {
        try (InputStream in = fileStorage.open(document.getStoragePath());
             PDDocument pdf = PDDocument.load(in)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setLineSeparator("\n");
            return new PdfLayer(stripper.getText(pdf), pdf.getNumberOfPages());
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "PDF 解析失败：" + ex.getMessage());
        }
    }

    private byte[] readBytes(Document document) {
        try (InputStream in = fileStorage.open(document.getStoragePath())) {
            return in.readAllBytes();
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "文件读取失败");
        }
    }

    private record PdfLayer(String text, int pageCount) {
    }

    private String readDocx(Document document) {
        try (InputStream in = fileStorage.open(document.getStoragePath());
             ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                // 部分打包工具用反斜杠分隔路径，统一成规范写法
                if (!"word/document.xml".equals(entry.getName().replace('\\', '/'))) {
                    continue;
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                zip.transferTo(buffer);
                return docxToText(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
            }
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "文件读取失败");
        }
        throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, "docx 结构不完整");
    }

    /** 段落转行，保留段内文本，过滤域代码等非正文节点 */
    String docxToText(String xml) {
        StringBuilder text = new StringBuilder();
        Matcher paragraph = DOCX_PARAGRAPH.matcher(xml);
        while (paragraph.find()) {
            Matcher run = DOCX_TEXT.matcher(paragraph.group());
            StringBuilder line = new StringBuilder();
            while (run.find()) {
                line.append(unescape(run.group(1)));
            }
            if (!line.isEmpty()) {
                text.append(line).append('\n');
            }
        }
        return text.toString();
    }

    private String unescape(String value) {
        return value.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&");
    }
}
