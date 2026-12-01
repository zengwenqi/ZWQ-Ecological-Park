-- 扫描件 PDF：记录用户是否强制 OCR，自动识别无需落库标记
ALTER TABLE `document`
    ADD COLUMN `ocr_flag` TINYINT NOT NULL DEFAULT 0 COMMENT '扫描件 OCR：0 自动识别 1 强制 OCR' AFTER `page_count`;
