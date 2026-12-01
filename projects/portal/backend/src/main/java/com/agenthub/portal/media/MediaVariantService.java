package com.agenthub.portal.media;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import net.coobird.thumbnailator.Thumbnails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 图片变体生成：上传时一次性产出 thumb / sm / md，前台用 srcset 选最合适的一档。
 *
 * <p>生成失败不阻断上传：原图仍然可用，只是退化为单图；失败原因会写进资产告警。</p>
 */
@Service
public class MediaVariantService {

    private static final Logger log = LoggerFactory.getLogger(MediaVariantService.class);

    public record Preset(String name, int width) {
    }

    public static final List<Preset> PRESETS = List.of(
            new Preset("thumb", 320),
            new Preset("sm", 640),
            new Preset("md", 1280));

    public record Generated(String preset, String format, byte[] bytes, int width, int height) {
    }

    public record Analysis(Integer width, Integer height, String dominant, String format,
                           List<Generated> variants, List<String> warnings) {
        public static Analysis empty(String warning) {
            return new Analysis(null, null, null, null, List.of(),
                    warning == null ? List.of() : List.of(warning));
        }
    }

    public boolean supports(String contentType) {
        return "image/jpeg".equals(contentType) || "image/png".equals(contentType);
    }

    public Analysis analyze(byte[] source, String contentType) {
        if (!supports(contentType)) {
            return Analysis.empty("该格式不生成缩放变体，前台将直接使用原图");
        }
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(source));
        } catch (IOException ex) {
            log.warn("图片解析失败，跳过变体生成：{}", ex.getMessage());
            return Analysis.empty("图片解析失败，已保留原图");
        }
        if (image == null) {
            return Analysis.empty("图片解析失败，已保留原图");
        }

        int width = image.getWidth();
        int height = image.getHeight();
        String format = "image/png".equals(contentType) ? "png" : "jpg";
        String dominant = dominantColor(image);
        List<Generated> variants = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        for (Preset preset : PRESETS) {
            int target = Math.min(preset.width(), width);
            if (target < 120) {
                continue;
            }
            if (target >= width) {
                // 原图本身就不够大，无需生成同尺寸副本
                continue;
            }
            try {
                BufferedImage scaled = Thumbnails.of(image)
                        .width(target)
                        .asBufferedImage();
                byte[] bytes = encode(scaled, format);
                variants.add(new Generated(preset.name(), format, bytes, scaled.getWidth(), scaled.getHeight()));
            } catch (IOException | RuntimeException ex) {
                String warning = preset.name() + " 变体生成失败：" + ex.getMessage();
                warnings.add(warning);
                log.warn("{}（{}）", warning, contentType);
            }
        }
        return new Analysis(width, height, dominant, format, List.copyOf(variants), List.copyOf(warnings));
    }

    private byte[] encode(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if ("jpg".equals(format)) {
            BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = rgb.createGraphics();
            try {
                graphics.setColor(Color.WHITE);
                graphics.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
                graphics.drawImage(image, 0, 0, null);
            } finally {
                graphics.dispose();
            }
            ImageIO.write(rgb, "jpg", out);
        } else {
            ImageIO.write(image, "png", out);
        }
        return out.toByteArray();
    }

    private String dominantColor(BufferedImage image) {
        try {
            BufferedImage one = Thumbnails.of(image).size(1, 1).asBufferedImage();
            int rgb = one.getRGB(0, 0);
            return String.format("#%06x", rgb & 0xFFFFFF);
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }
}
