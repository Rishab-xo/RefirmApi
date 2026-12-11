package com.app.refirm.inspector;

import com.app.refirm.core.config.AwsS3Properties;
import com.app.refirm.inspector.dto.InspectorDTOs.DrawerPage;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.R2PrecedentContentStore;
import com.app.refirm.inspector.service.S3PrecedentContentStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class S3PrecedentContentStoreTest {

    private static final String JUDGMENTS_BUCKET = "refirmai-judgments-prod-212810920407-ap-south-1-an";
    private final ObjectMapper objectMapper = new ObjectMapper();

    private S3PrecedentContentStore createStore(
            S3Client s3Client,
            PrecedentIndexRepository repo,
            R2PrecedentContentStore r2Fallback,
            boolean fallbackEnabled
    ) {
        AwsS3Properties props = new AwsS3Properties("ap-south-1", JUDGMENTS_BUCKET, "user-docs-bucket");
        return new S3PrecedentContentStore(s3Client, props, objectMapper, repo, r2Fallback, fallbackEnabled);
    }

    @Test
    @DisplayName("Uploads and reads gzipped List<DrawerPage> preserving exact object key")
    void writeAndReadGzippedPages() throws Exception {
        S3Client mockS3 = mock(S3Client.class);
        S3PrecedentContentStore store = createStore(mockS3, null, null, false);

        List<DrawerPage> expected = List.of(
                new DrawerPage(1, "Page 1 content", List.of("Prop 1")),
                new DrawerPage(2, "Page 2 content", List.of())
        );

        String key = "judgments/SC/SC_1985_001.json.gz";
        store.writePages(key, expected, true);

        ArgumentCaptor<PutObjectRequest> putReqCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(mockS3).putObject(putReqCaptor.capture(), any(RequestBody.class));
        assertEquals(JUDGMENTS_BUCKET, putReqCaptor.getValue().bucket());
        assertEquals(key, putReqCaptor.getValue().key());
        assertEquals("gzip", putReqCaptor.getValue().contentEncoding());
        assertEquals("application/json", putReqCaptor.getValue().contentType());

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(baos)) {
            gz.write(objectMapper.writeValueAsBytes(expected));
        }
        ResponseInputStream<GetObjectResponse> s3Stream = new ResponseInputStream<>(
                GetObjectResponse.builder().contentEncoding("gzip").build(),
                AbortableInputStream.create(new ByteArrayInputStream(baos.toByteArray()))
        );
        when(mockS3.getObject(any(GetObjectRequest.class))).thenReturn(s3Stream);

        Optional<List<DrawerPage>> loaded = store.loadPages("SC_1985_001", key);
        assertTrue(loaded.isPresent());
        assertEquals(2, loaded.get().size());
        assertEquals("Page 1 content", loaded.get().get(0).pageMarkdown());
    }

    @Test
    @DisplayName("Checks existence and deletes object on S3")
    void existsAndDelete() {
        S3Client mockS3 = mock(S3Client.class);
        S3PrecedentContentStore store = createStore(mockS3, null, null, false);

        when(mockS3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(128L).build())
                .thenThrow(NoSuchKeyException.builder().message("Missing").build());

        assertTrue(store.exists("judgments/SC/1.json.gz"));
        assertFalse(store.exists("judgments/SC/missing.json.gz"));

        store.deleteObject("judgments/SC/1.json.gz");
        ArgumentCaptor<DeleteObjectRequest> delCaptor = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(mockS3).deleteObject(delCaptor.capture());
        assertEquals(JUDGMENTS_BUCKET, delCaptor.getValue().bucket());
        assertEquals("judgments/SC/1.json.gz", delCaptor.getValue().key());
    }

    @Test
    @DisplayName("Falls back to R2 when missing from S3 and fallbackEnabled=true, or skips R2 when disabled")
    void r2FallbackBehavior() {
        S3Client mockS3 = mock(S3Client.class);
        when(mockS3.getObject(any(GetObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("Not in S3 yet").build());

        R2PrecedentContentStore mockR2 = mock(R2PrecedentContentStore.class);
        List<DrawerPage> r2Pages = List.of(new DrawerPage(1, "From R2", List.of()));
        when(mockR2.loadPages("SC_1", "judgments/SC/SC_1.json.gz")).thenReturn(Optional.of(r2Pages));

        S3PrecedentContentStore withFallback = createStore(mockS3, null, mockR2, true);
        Optional<List<DrawerPage>> res1 = withFallback.loadPages("SC_1", "judgments/SC/SC_1.json.gz");
        assertTrue(res1.isPresent());
        assertEquals("From R2", res1.get().get(0).pageMarkdown());

        S3PrecedentContentStore withoutFallback = createStore(mockS3, null, mockR2, false);
        Optional<List<DrawerPage>> res2 = withoutFallback.loadPages("SC_1", "judgments/SC/SC_1.json.gz");
        assertTrue(res2.isEmpty());
    }
}
