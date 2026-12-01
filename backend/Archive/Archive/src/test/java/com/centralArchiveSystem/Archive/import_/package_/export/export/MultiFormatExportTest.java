package com.centralArchiveSystem.Archive.import_.package_.export.export;

import com.centralArchiveSystem.Archive.import_.package_.SealedPackageDecryptor;
import com.centralArchiveSystem.Archive.import_.package_.SealedPackageInspector;
import com.centralArchiveSystem.Archive.import_.package_.SealedPayloadCanonicalizer;
import com.centralArchiveSystem.Archive.import_.package_.PackageArchiveService;
import com.centralArchiveSystem.Archive.project.file.FileEntity;
import com.centralArchiveSystem.Archive.project.file.FileRepository;
import com.centralArchiveSystem.Archive.project.file.MinioService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.pdfbox.Loader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MultiFormatExportTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void validatesFormatsAndRequiresStrongPassphraseForEncryption() {
        UUID id = UUID.randomUUID();
        var options = new ExportRequest.ExportProtection(true, "SHA256", "NONE", null);
        new ExportRequest(List.of(id), "ALL",
                new ExportRequest.ExportContents(true, true), "ZIP", options).validateOptions();
        new ExportRequest(List.of(id), "ALL",
                new ExportRequest.ExportContents(true, false), "XLSX", options).validateOptions();
        new ExportRequest(List.of(id), "ALL",
                new ExportRequest.ExportContents(true, false), "PDF", options).validateOptions();
        var secured = new ExportRequest.ExportProtection(true, "SHA256", "PASSPHRASE",
                "VeryStrongPassphrase123!");
        new ExportRequest(List.of(id), "ALL",
                new ExportRequest.ExportContents(true, true), "PKG", secured).validateOptions();
        assertThrows(IllegalArgumentException.class,
                () -> new ExportRequest(List.of(id), "ALL", null, "PDF", secured).validateOptions());
        assertThrows(IllegalArgumentException.class,
                () -> new ExportRequest(List.of(id), "ALL", null, "PKG",
                        new ExportRequest.ExportProtection(true, "SHA256", "PASSPHRASE", "weak"))
                        .validateOptions());
        assertFalse(secured.toString().contains("VeryStrongPassphrase123!"));
    }

    @Test
    void zipContainsOriginalFilesAndCsvInventoryWithIntegrity(@TempDir Path temp) throws Exception {
        byte[] bytes = "sample file bytes".getBytes(StandardCharsets.UTF_8);
        UUID projectId = UUID.randomUUID(), fileId = UUID.randomUUID();
        FileEntity entity = new FileEntity();
        entity.setId(fileId);
        entity.setProjectId(projectId);
        entity.setBucketName("bucket");
        entity.setObjectKey("test/123.txt");
        FileRepository files = mock(FileRepository.class);
        MinioService storage = mock(MinioService.class);
        when(files.findById(fileId)).thenReturn(Optional.of(entity));
        when(storage.downloadFile("bucket", "test/123.txt"))
                .thenAnswer(invocation -> new ByteArrayInputStream(bytes));
        var writer = new ExportAlternativeWriter(files, storage, "");
        JsonNode manifest = manifest(projectId, fileId, bytes);
        UUID duplicateId = UUID.randomUUID();
        byte[] otherBytes = "second file bytes".getBytes(StandardCharsets.UTF_8);
        FileEntity second = new FileEntity();
        second.setId(duplicateId);
        second.setProjectId(projectId);
        second.setBucketName("bucket");
        second.setObjectKey("test/456.bin");
        when(files.findById(duplicateId)).thenReturn(Optional.of(second));
        when(storage.downloadFile("bucket", "test/456.bin"))
                .thenAnswer(invocation -> new ByteArrayInputStream(otherBytes));
        ArrayNode documents = (ArrayNode) manifest.at("/projects/0/files");
        ObjectNode other = documents.get(0).deepCopy();
        other.put("file_id", duplicateId.toString());
        other.put("size_bytes", otherBytes.length);
        other.put("checksum_sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(otherBytes)));
        documents.add(other);
        Path output = temp.resolve("projects.zip");
        writer.write("ZIP", output, manifest);
        try (var zip = FileSystems.newFileSystem(output)) {
            assertTrue(Files.readString(zip.getPath("/inventory.csv")).contains("ملف.txt"));
            Path version = zip.getPath("/projects/" + projectId + "/version-1");
            Path copy = zip.getPath("/projects/" + projectId + "/duplicates/version-1/" + duplicateId);
            for (Path dir : List.of(version, copy)) {
                Path archivedFile = dir.resolve("ملف.txt");
                Path extracted = temp.resolve(dir.toString().substring(1)).resolve(archivedFile.getFileName().toString());
                Files.createDirectories(extracted.getParent());
                Files.copy(archivedFile, extracted);
                assertArrayEquals(dir.equals(version) ? bytes : otherBytes, Files.readAllBytes(extracted));
            }
        }
    }

    @Test
    void extractsPortableNamesWithoutDamagingArabicOrTheExtension() {
        assertEquals("مخطط نهائي (٢).pdf", ExportFileName.leaf("مخطط نهائي (٢).pdf"));
        assertEquals(".._ملف_.txt", ExportFileName.leaf("../ملف?.txt"));
        assertEquals("_CON.txt", ExportFileName.leaf("CON.txt"));
        assertEquals("document", ExportFileName.leaf(".."));
        String limited = ExportFileName.leaf("م".repeat(220) + ".pdf");
        assertTrue(limited.endsWith(".pdf"));
        assertTrue(limited.getBytes(StandardCharsets.UTF_8).length <= 255);
        assertEquals(ExportFileName.comparisonKey("É.TXT"), ExportFileName.comparisonKey("E\u0301.txt"));
    }

    @Test
    void xlsxHasArabicInventoryAndNeverEmbedsFileContents() throws Exception {
        byte[] content = "secret raw file content".getBytes(StandardCharsets.UTF_8);
        JsonNode manifest = manifest(UUID.randomUUID(), UUID.randomUUID(), content);
        var writer = new ExportAlternativeWriter(mock(FileRepository.class),
                mock(MinioService.class), "");
        Path output = Files.createTempFile("test-export-", ".xlsx");
        try {
            writer.write("XLSX", output, manifest);
            try (InputStream source = Files.newInputStream(output); XSSFWorkbook book = new XSSFWorkbook(source)) {
                var sheet = book.getSheet("المشاريع");
                assertNotNull(sheet);
                assertTrue(sheet.isRightToLeft());
                assertEquals("اسم المشروع", sheet.getRow(0).getCell(0).getStringCellValue());
                assertEquals("العنوان", sheet.getRow(1).getCell(0).getStringCellValue());
                assertEquals(7, sheet.getRow(0).getLastCellNum());
                for (var cell : sheet.getRow(0)) {
                    assertFalse(cell.getStringCellValue().contains("حجم"),
                            "Business XLSX reports must not expose package/file size columns");
                }
            }
        } finally { Files.deleteIfExists(output); }
    }

    @Test
    void xlsxGroupsMultipleVersionsIntoOneLogicalProjectRow() throws Exception {
        UUID family = UUID.randomUUID();
        String json = """
                {"projects":[
                  {"project_id":"%s","project_uid":"%s","version_no":1,"is_latest_version":false,
                   "name":"Shared project","project_number":"A-100","year":2026,"source_status":"REJECTED",
                   "files":[{"original_name":"old.pdf","size_bytes":100}]},
                  {"project_id":"%s","project_uid":"%s","version_no":2,"is_latest_version":true,
                   "name":"Shared project","project_number":"A-100","year":2026,"source_status":"APPROVED",
                   "files":[{"original_name":"new.pdf","size_bytes":200},{"original_name":"report.pdf","size_bytes":300}]}
                ]}
                """.formatted(UUID.randomUUID(), family, UUID.randomUUID(), family);
        JsonNode manifest = mapper.readTree(json);
        var writer = new ExportAlternativeWriter(mock(FileRepository.class),
                mock(MinioService.class), "");
        Path output = Files.createTempFile("test-export-family-", ".xlsx");
        try {
            writer.write("XLSX", output, manifest);
            try (InputStream source = Files.newInputStream(output); XSSFWorkbook book = new XSSFWorkbook(source)) {
                var projects = book.getSheet("المشاريع");
                var versions = book.getSheet("تفاصيل الإصدارات");
                assertNotNull(projects);
                assertNotNull(versions);
                assertEquals(2, projects.getPhysicalNumberOfRows(),
                        "One logical project must occupy one summary row regardless of version count");
                assertEquals(3, versions.getPhysicalNumberOfRows(),
                        "The separate version sheet must preserve the two historical version records");
                assertEquals("Shared project", projects.getRow(1).getCell(0).getStringCellValue());
                assertEquals(2, projects.getRow(1).getCell(3).getNumericCellValue());
                assertEquals("APPROVED", projects.getRow(1).getCell(5).getStringCellValue());
                assertEquals(3, projects.getRow(1).getCell(6).getNumericCellValue());
            }
        } finally { Files.deleteIfExists(output); }
    }

    @Test
    void pdfWithInstalledArabicFontCreatesActualDocument() throws Exception {
        Path font = Path.of("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf");
        Assumptions.assumeTrue(Files.isRegularFile(font));
        var writer = new ExportAlternativeWriter(mock(FileRepository.class),
                mock(MinioService.class), font.toString());
        Path pdf = Files.createTempFile("test-export-", ".pdf");
        try {
            writer.write("PDF", pdf, manifest(UUID.randomUUID(), UUID.randomUUID(),
                    "contents".getBytes(StandardCharsets.UTF_8)));
            try (var doc = Loader.loadPDF(pdf.toFile())) {
                assertEquals(1, doc.getNumberOfPages());
            }
        } finally { Files.deleteIfExists(pdf); }
    }

    @Test
    void encryptedPkgCanBeInspectedAndDecryptedByExistingImporter() throws Exception {
        byte[] fileBytes = "verified inner archive file contents".getBytes(StandardCharsets.UTF_8);
        JsonNode manifest = manifest(UUID.randomUUID(), UUID.randomUUID(), fileBytes);
        byte[] payload;
        try (var bytes = new java.io.ByteArrayOutputStream();
             ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(mapper.writeValueAsBytes(manifest));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("files/sample.txt"));
            zip.write(fileBytes);
            zip.closeEntry();
            zip.finish();
            payload = bytes.toByteArray();
        }
        Path source = Files.createTempFile("inner-test-", ".pkg");
        Path encrypted = Files.createTempFile("sealed-test-", ".nxpkg");
        try {
            Files.write(source, payload);
            var writer = new ExportEncryptedPackageWriter(mapper);
            writer.seal(source, encrypted, manifest, "TestSecretStrongPassphrase2026!");
            byte[] bytes = Files.readAllBytes(encrypted);
            MockMultipartFile upload = new MockMultipartFile("package_file", "export.nxpkg",
                    "application/octet-stream", bytes);
            var inspector = new SealedPackageInspector(mapper);
            var inspected = inspector.inspect(upload);
            assertTrue(inspected.signatureValid());
            assertTrue(inspected.payloadHashValid());
            var decryptor = new SealedPackageDecryptor();
            try (var decrypted = decryptor.decrypt(upload, inspected, "TestSecretStrongPassphrase2026!")) {
                assertArrayEquals(payload, Files.readAllBytes(decrypted.path()));
                var canonicalizer = new SealedPayloadCanonicalizer(mapper);
                try (var canonical = canonicalizer.canonicalize(decrypted.path(), inspected.header());
                     InputStream pkg = Files.newInputStream(canonical.path())) {
                    var verification = new PackageArchiveService(mapper, "1.0,2.0")
                            .verifyContents(pkg, canonical.manifestHash(), "2.0");
                    assertTrue(verification.errors().isEmpty(), verification.errors().toString());
                    assertTrue(verification.filesValid());
                    assertTrue(verification.manifestHashValid());
                    assertTrue(verification.schemaVersionValid());
                }
            }
            assertThrows(IllegalArgumentException.class, () -> {
                try (var ignored = decryptor.decrypt(upload, inspected, "WrongPasswordThatIsLongEnough")) {}
            });
            assertFalse(inspected.headerJson().contains("TestSecretStrongPassphrase2026!"));
        } finally {
            Files.deleteIfExists(source);
            Files.deleteIfExists(encrypted);
        }
    }

    private JsonNode manifest(UUID projectId, UUID fileId, byte[] content) throws Exception {
        String json = """
                {"package_uuid":"%s","package_name":"test-export.pkg","schema_version":"2.0",
                "source_terminal_uuid":"%s",
                "projects":[{"project_id":"%s","project_uid":"%s","version_no":1,
                "is_latest_version":true,"name":"العنوان","project_number":"A-100",
                "year":2026,"files":[{"project_id":"%s","file_id":"%s",
                "original_name":"ملف.txt","extension":"txt","size_bytes":%d,
                "checksum_sha256":"%s","object_key":"files/sample.txt"}]}]}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), projectId, UUID.randomUUID(),
                projectId, fileId, content.length, HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(content)));
        return mapper.readTree(json);
    }
}
