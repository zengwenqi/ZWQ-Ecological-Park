package com.agenthub.attachment.storage;

import com.agenthub.common.error.BusinessException;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MinIO 存储实现：桶自动创建、读写删调用与路径校验。
 */
class MinioFileStorageTest {

    private final MinioClient client = mock(MinioClient.class);
    private final MinioFileStorage storage = new MinioFileStorage(client, "agenthub");

    @Test
    void createsBucketOnFirstStore() throws Exception {
        when(client.bucketExists(any(BucketExistsArgs.class))).thenReturn(false);

        storage.store(new ByteArrayInputStream("hello".getBytes()), "attachments/u1/a.txt");

        verify(client).makeBucket(any(MakeBucketArgs.class));
        verify(client).putObject(any(PutObjectArgs.class));
    }

    @Test
    void skipsBucketCreationWhenExists() throws Exception {
        when(client.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);

        storage.store(new ByteArrayInputStream("hello".getBytes()), "attachments/u1/a.txt");
        storage.store(new ByteArrayInputStream("again".getBytes()), "attachments/u1/b.txt");

        verify(client, times(2)).putObject(any(PutObjectArgs.class));
        verify(client, never()).makeBucket(any(MakeBucketArgs.class));
    }

    @Test
    void opensAndDeletesObject() throws Exception {
        when(client.getObject(any(GetObjectArgs.class))).thenReturn(null);

        assertThat(storage.open("docs/1.pdf")).isNull();
        storage.delete("docs/1.pdf");

        verify(client).getObject(any(GetObjectArgs.class));
        verify(client).removeObject(any(RemoveObjectArgs.class));
    }

    @Test
    void rejectsTraversalPathBeforeAccessingMinio() throws Exception {
        assertThatThrownBy(() -> storage.store(new ByteArrayInputStream(new byte[0]), "../secret"))
                .isInstanceOf(BusinessException.class);

        verify(client, never()).putObject(any(PutObjectArgs.class));
    }
}
