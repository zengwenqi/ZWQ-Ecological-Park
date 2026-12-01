-- 扫描件 OCR 截断信息：智能面受 max_pages 限制只处理前 N 页时，前端需要提示用户
ALTER TABLE `document`
    ADD COLUMN `ocr_truncated` TINYINT NOT NULL DEFAULT 0 COMMENT 'OCR 仅处理部分页面时置 1' AFTER `ocr_flag`,
    ADD COLUMN `ocr_processed_pages` INT NOT NULL DEFAULT 0 COMMENT 'OCR 实际处理页数' AFTER `ocr_truncated`;
