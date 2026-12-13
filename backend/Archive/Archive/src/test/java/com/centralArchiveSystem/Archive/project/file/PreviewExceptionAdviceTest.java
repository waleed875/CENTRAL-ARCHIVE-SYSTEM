package com.centralArchiveSystem.Archive.project.file;

import com.centralArchiveSystem.Archive.common.exception.GlobalExceptionHandler;
import com.centralArchiveSystem.Archive.project.file.dto.FileResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PreviewExceptionAdviceTest {
    @Test
    void intentionalStatusesAreNotConvertedTo500() {
        var advice = new PreviewExceptionAdvice();
        for (var status : new HttpStatus[]{HttpStatus.PAYLOAD_TOO_LARGE,
                HttpStatus.UNPROCESSABLE_ENTITY, HttpStatus.TOO_MANY_REQUESTS,
                HttpStatus.BAD_GATEWAY, HttpStatus.FORBIDDEN}) {
            var response = advice.handlePreviewStatus(new ResponseStatusException(status, "private /storage/path"));
            assertEquals(status, response.getStatusCode());
            assertNotNull(response.getBody());
            assertEquals("PREVIEW_HTTP_" + status.value(), response.getBody().getData().getCode());
            assertFalse(response.getBody().getData().getMessage().contains("/storage/path"));
        }
    }

    @Test
    void mvcPrefersPreviewAdviceToGlobalCatchAll() throws Exception {
        UUID id = UUID.randomUUID();
        FileService files = mock(FileService.class);
        FileResponse metadata = mock(FileResponse.class);
        when(metadata.originalName()).thenReturn("document.pdf");
        when(metadata.mimeType()).thenReturn("application/pdf");
        when(metadata.sizeBytes()).thenReturn(1024L);
        when(files.getFileMetadata(id)).thenReturn(metadata);
        PdfPreviewService pdf = mock(PdfPreviewService.class);
        when(pdf.inspect(id, 1024L)).thenThrow(new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_ENTITY, "يحتوي PDF على أكثر من 500 صفحة؛ لا تتوفر معاينة لهذا المستند"));
        when(pdf.renderPage(id, 1024L, 1)).thenThrow(new ResponseStatusException(
                HttpStatus.TOO_MANY_REQUESTS, "يوجد عدد كبير من معاينات PDF قيد التنفيذ؛ حاول مجددًا"));
        var mvc = MockMvcBuilders.standaloneSetup(new FilePreviewController(files,
                mock(FilePreviewService.class), mock(OfficePreviewService.class), pdf))
                .setControllerAdvice(new GlobalExceptionHandler(), new PreviewExceptionAdvice()).build();
        mvc.perform(get("/api/v1/files/{id}/preview/pdf/info", id))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.data.code").value("PREVIEW_HTTP_422"))
                .andExpect(jsonPath("$.data.message").value("يحتوي PDF على أكثر من 500 صفحة؛ لا تتوفر معاينة لهذا المستند"));
        mvc.perform(get("/api/v1/files/{id}/preview/pdf/pages/1", id))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.data.code").value("PREVIEW_HTTP_429"));
    }
}
