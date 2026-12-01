package com.agenthub.attachment.storage;

import java.io.InputStream;

/**
 * 对象存储抽象：本地磁盘实现用于开发，生产可替换为 MinIO 等实现。
 */
public interface FileStorage {

    void store(InputStream source, String relativePath);

    /**
     * 打开文件流，调用方负责关闭。
     */
    InputStream open(String relativePath);

    void delete(String relativePath);
}
