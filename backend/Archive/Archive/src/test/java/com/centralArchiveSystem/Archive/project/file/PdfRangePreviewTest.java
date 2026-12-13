package com.centralArchiveSystem.Archive.project.file;

import com.centralArchiveSystem.Archive.project.file.dto.FileResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PdfRangePreviewTest {
    @Test
    void largePdfUsesMinioRangeWithoutRasterizingOrSpooling() throws Exception {
        UUID id=UUID.randomUUID();
        long total=2L*1024*1024*1024;
        FileService files=mock(FileService.class);
        FileResponse metadata=mock(FileResponse.class);
        when(metadata.originalName()).thenReturn("large.pdf");
        when(metadata.mimeType()).thenReturn("application/pdf");
        when(metadata.sizeBytes()).thenReturn(total);
        when(files.getFileMetadata(id)).thenReturn(metadata);
        when(files.downloadFileRange(id,total-4,4)).thenReturn(new ByteArrayInputStream(new byte[]{1,2,3,4}));
        PdfPreviewService pdf=mock(PdfPreviewService.class);
        var controller=new FilePreviewController(files,mock(FilePreviewService.class),mock(OfficePreviewService.class),pdf);
        var response=controller.preview(id,"bytes="+(total-4)+"-"+(total-1));
        assertEquals(HttpStatus.PARTIAL_CONTENT,response.getStatusCode());
        assertEquals("bytes "+(total-4)+"-"+(total-1)+"/"+total,response.getHeaders().getFirst(HttpHeaders.CONTENT_RANGE));
        assertEquals("bytes",response.getHeaders().getFirst(HttpHeaders.ACCEPT_RANGES));
        assertEquals(4L,response.getHeaders().getContentLength());
        assertEquals("application/pdf",response.getHeaders().getContentType().toString());
        var out=new ByteArrayOutputStream();
        response.getBody().writeTo(out);
        assertArrayEquals(new byte[]{1,2,3,4},out.toByteArray());
        verify(files,never()).downloadFile(id);
        verifyNoInteractions(pdf);
    }

    @Test
    void metadataPermissionFailurePreventsAnyRangeRead() {
        UUID id=UUID.randomUUID();
        FileService files=mock(FileService.class);
        when(files.getFileMetadata(id)).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        var controller=new FilePreviewController(files,mock(FilePreviewService.class),mock(OfficePreviewService.class),mock(PdfPreviewService.class));
        assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,()->controller.preview(id,"bytes=0-0")).getStatusCode());
        verify(files,never()).downloadFileRange(any(),anyLong(),anyLong());
        verify(files,never()).downloadFile(any());
    }
}
