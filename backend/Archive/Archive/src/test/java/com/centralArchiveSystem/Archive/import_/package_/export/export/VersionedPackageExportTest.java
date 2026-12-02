package com.centralArchiveSystem.Archive.import_.package_.export.export;

import com.centralArchiveSystem.Archive.auth.ConfidentialityAccessService;
import com.centralArchiveSystem.Archive.config.MinioConfig;
import com.centralArchiveSystem.Archive.import_.package_.PackageArchiveService;
import com.centralArchiveSystem.Archive.project.file.FileEntity;
import com.centralArchiveSystem.Archive.project.file.FileRepository;
import com.centralArchiveSystem.Archive.project.file.MinioService;
import com.centralArchiveSystem.Archive.project.member.ProjectMemberRepository;
import com.centralArchiveSystem.Archive.project.project.Project;
import com.centralArchiveSystem.Archive.project.project.ProjectRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VersionedPackageExportTest {

    @Test
    void selectedHistoricalVersionExportsEntireFamilyWithFilesAndValidV2Manifest() throws Exception {
        ProjectRepository projects = mock(ProjectRepository.class);
        ProjectMemberRepository members = mock(ProjectMemberRepository.class);
        FileRepository files = mock(FileRepository.class);
        MinioService minio = mock(MinioService.class);
        ProjectExportRepository exports = mock(ProjectExportRepository.class);
        ConfidentialityAccessService clearance = mock(ConfidentialityAccessService.class);
        MinioConfig config = new MinioConfig();
        config.setBucket("test-bucket");
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        PackageArchiveService archive = new PackageArchiveService(mapper, "1.0,2.0");

        UUID familyUid = UUID.randomUUID();
        UUID org = UUID.randomUUID();
        Project first = project(UUID.randomUUID(), familyUid, org, 1, null, false);
        Project second = project(UUID.randomUUID(), familyUid, org, 2, first.getId(), true);
        first.setName("الاسم السابق");
        second.setName("تأهيل المبنى");
        byte[] b1 = "v1-content".getBytes(StandardCharsets.UTF_8);
        byte[] b2 = "{\"version\":2}".getBytes(StandardCharsets.UTF_8);
        FileEntity file1 = file(first.getId(), b1, "تقرير المشروع.txt");
        FileEntity file2 = file(second.getId(), b2, "manifest.json");
        file2.setExtension("json");
        file2.setMimeType("application/json");

        when(projects.findById(first.getId())).thenReturn(Optional.of(first));
        when(projects.findById(second.getId())).thenReturn(Optional.of(second));
        when(projects.findByProjectUidOrderByVersionNoAsc(familyUid))
                .thenReturn(List.of(first, second));
        when(members.findByProjectId(any())).thenReturn(List.of());
        when(files.findByProjectIdAndDeletedAtIsNull(first.getId())).thenReturn(List.of(file1));
        when(files.findByProjectIdAndDeletedAtIsNull(second.getId())).thenReturn(List.of(file2));
        when(files.findById(file1.getId())).thenReturn(Optional.of(file1));
        when(files.findById(file2.getId())).thenReturn(Optional.of(file2));
        when(minio.downloadFile("test-bucket", file1.getObjectKey()))
                .thenAnswer(ignored -> new ByteArrayInputStream(b1));
        when(minio.downloadFile("test-bucket", file2.getObjectKey()))
                .thenAnswer(ignored -> new ByteArrayInputStream(b2));
        when(exports.save(any(ProjectExport.class))).thenAnswer(inv -> inv.getArgument(0));

        AtomicReference<byte[]> packageBytes = new AtomicReference<>();
        doAnswer(inv -> { packageBytes.set(((InputStream)inv.getArgument(0)).readAllBytes()); return null; })
                .when(minio).uploadRaw(any(InputStream.class), eq("test-bucket"), anyString(),
                        eq("application/octet-stream"), anyLong());

        ExportService service = new ExportService(projects, members, files, minio, config, exports,
                mapper, archive, clearance, UUID.randomUUID());
        ExportRequest request = new ExportRequest(List.of(second.getId(), first.getId()),
                "ALL", new ExportRequest.ExportContents(true, true),
                "PKG", new ExportRequest.ExportProtection(true, "SHA256"));

        ExportPreviewResponse preview = service.preview(request);
        assertEquals(2, preview.selectedProjects());
        assertEquals(1, preview.projectFamilies());
        assertEquals(2, preview.versions());
        assertEquals(2, preview.files());

        ProjectExport result = service.createExport(request, UUID.randomUUID(), "export-test");
        assertEquals("2.0", result.getSchemaVersion());
        assertEquals("EXPORTED", result.getStatus());
        assertEquals(2, result.getProjectsCount());
        assertEquals(2, result.getFilesCount());
        JsonNode manifest = mapper.readTree(result.getManifestData());
        assertEquals(2, manifest.path("projects").size());
        JsonNode firstVersion = manifest.path("projects").get(0);
        JsonNode secondVersion = manifest.path("projects").get(1);
        assertEquals(familyUid.toString(), firstVersion.path("project_uid").asText());
        assertEquals(1, firstVersion.path("version_no").asInt());
        assertFalse(firstVersion.path("is_latest_version").asBoolean());
        assertEquals(first.getId().toString(), secondVersion.path("previous_project_id").asText());
        assertEquals(2, secondVersion.path("version_no").asInt());
        assertTrue(secondVersion.path("is_latest_version").asBoolean());
        assertEquals("files/تأهيل المبنى/version-1/تقرير المشروع.txt",
                firstVersion.at("/files/0/object_key").asText());
        assertEquals("files/تأهيل المبنى/version-2/manifest.json",
                secondVersion.at("/files/0/object_key").asText());
        assertNotNull(packageBytes.get());

        PackageArchiveService.Verification verified = archive.verifyContents(
                new ByteArrayInputStream(packageBytes.get()), result.getManifestHash(), "2.0");
        assertTrue(verified.errors().isEmpty(), verified.errors().toString());
        assertTrue(verified.manifestHashValid());
        assertTrue(verified.filesValid());
        assertTrue(verified.schemaVersionValid());
        assertEquals(2, verified.filesCount());
        verify(clearance, atLeastOnce()).requireReadAccess(first.getConfidentialityLevelId());
        verify(clearance, atLeastOnce()).requireReadAccess(second.getConfidentialityLevelId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ZIP", "PKG"})
    void sameTitleAndFilenameKeepSeparateProjects(String format) throws Exception {
        var projects = mock(ProjectRepository.class);
        var files = mock(FileRepository.class);
        var storage = mock(MinioService.class);
        var exports = mock(ProjectExportRepository.class);
        var config = new MinioConfig();
        config.setBucket("test-bucket");
        var mapper = new ObjectMapper().findAndRegisterModules();
        var archive = new PackageArchiveService(mapper, "1.0");
        var service = new ExportService(projects, mock(ProjectMemberRepository.class), files, storage,
                config, exports, mapper, archive, mock(ConfidentialityAccessService.class), UUID.randomUUID());
        ReflectionTestUtils.setField(service, "alternativeWriter", new ExportAlternativeWriter(files, storage, ""));
        var stored = new AtomicReference<byte[]>();
        when(exports.save(any(ProjectExport.class))).thenAnswer(inv -> inv.getArgument(0));
        doAnswer(inv -> { stored.set(((InputStream) inv.getArgument(0)).readAllBytes()); return null; })
                .when(storage).uploadRaw(any(InputStream.class), eq("test-bucket"), anyString(), anyString(), anyLong());

        var ids = new ArrayList<UUID>();
        for (String code : List.of("A", "B")) {
            var project = project(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 3, null, true);
            project.setName("تأهيل المدارس");
            project.setProjectCode(code);
            ids.add(project.getId());
            byte[] bytes = code.getBytes(StandardCharsets.UTF_8);
            var document = file(project.getId(), bytes, "محضر.txt");
            when(projects.findById(project.getId())).thenReturn(Optional.of(project));
            when(files.findByProjectIdAndDeletedAtIsNull(project.getId())).thenReturn(List.of(document));
            when(files.findById(document.getId())).thenReturn(Optional.of(document));
            when(storage.downloadFile("test-bucket", document.getObjectKey()))
                    .thenAnswer(inv -> new ByteArrayInputStream(bytes));
        }
        var result = service.createExport(new ExportRequest(ids, "EXACT", null, format, null),
                UUID.randomUUID(), "test");
        Map<String, String> entries = new HashMap<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(stored.get()))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                entries.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        String root = format.equals("ZIP") ? "projects/" : "files/";
        for (String code : List.of("A", "B")) {
            String path = root + "تأهيل المدارس (" + code + ")/version-3/محضر.txt";
            assertEquals(code, entries.get(path));
            if (format.equals("ZIP")) assertTrue(entries.get("inventory.csv").contains(path));
        }
        if (format.equals("PKG")) {
            var verified = archive.verifyContents(new ByteArrayInputStream(stored.get()), result.getManifestHash(), "1.0");
            assertTrue(verified.errors().isEmpty(), verified.errors().toString());
            assertEquals(2, verified.filesCount());
        }
    }

    @Test
    void rejectedSelectedProjectCannotBePreviewedForExport() {
        ProjectRepository projects = mock(ProjectRepository.class);
        Project rejected = project(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, null, true);
        rejected.setStatus(Project.ProjectStatus.REJECTED);
        when(projects.findById(rejected.getId())).thenReturn(Optional.of(rejected));
        ConfidentialityAccessService clearance = mock(ConfidentialityAccessService.class);

        ExportService service = new ExportService(projects, mock(ProjectMemberRepository.class),
                mock(FileRepository.class), mock(MinioService.class), new MinioConfig(),
                mock(ProjectExportRepository.class), new ObjectMapper(),
                new PackageArchiveService(new ObjectMapper(), "1.0,2.0"), clearance, UUID.randomUUID());

        assertThrows(IllegalArgumentException.class, () -> service.preview(new ExportRequest(List.of(rejected.getId()))));
        assertThrows(IllegalArgumentException.class, () -> service.preview(new ExportRequest(
                List.of(rejected.getId()), "ALL",
                new ExportRequest.ExportContents(true, true), "PKG",
                new ExportRequest.ExportProtection(true, "SHA256"))));
        verify(projects, never()).findByProjectUidOrderByVersionNoAsc(any());
    }

    @Test
    void allVersionsExportRejectsFamilyContainingHistoricalRejectedVersion() {
        ProjectRepository projects = mock(ProjectRepository.class);
        UUID family = UUID.randomUUID();
        Project rejected = project(UUID.randomUUID(), family, UUID.randomUUID(), 1, null, false);
        rejected.setStatus(Project.ProjectStatus.REJECTED);
        Project approved = project(UUID.randomUUID(), family, rejected.getOrganizationId(), 2,
                rejected.getId(), true);
        when(projects.findById(approved.getId())).thenReturn(Optional.of(approved));
        when(projects.findByProjectUidOrderByVersionNoAsc(family)).thenReturn(List.of(rejected, approved));

        ExportService service = new ExportService(projects, mock(ProjectMemberRepository.class),
                mock(FileRepository.class), mock(MinioService.class), new MinioConfig(),
                mock(ProjectExportRepository.class), new ObjectMapper(),
                new PackageArchiveService(new ObjectMapper(), "1.0,2.0"),
                mock(ConfidentialityAccessService.class), UUID.randomUUID());
        ExportRequest request = new ExportRequest(List.of(approved.getId()), "ALL",
                new ExportRequest.ExportContents(true, true), "PKG",
                new ExportRequest.ExportProtection(true, "SHA256"));

        assertThrows(IllegalArgumentException.class, () -> service.preview(request),
                "A non-rejected latest version must not make its rejected historical version exportable");
    }

    @Test
    void refusesIncompleteVersionHistoryInsteadOfExportingSilentPartialPackage() {
        ProjectRepository projects = mock(ProjectRepository.class);
        ConfidentialityAccessService clearance = mock(ConfidentialityAccessService.class);
        Project first = project(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, null, false);
        when(projects.findById(first.getId())).thenReturn(Optional.of(first));
        when(projects.findByProjectUidOrderByVersionNoAsc(first.getProjectUid()))
                .thenReturn(List.of(first)); // missing latest version
        ExportService service = new ExportService(projects, mock(ProjectMemberRepository.class),
                mock(FileRepository.class), mock(MinioService.class), new MinioConfig(),
                mock(ProjectExportRepository.class), new ObjectMapper(),
                new PackageArchiveService(new ObjectMapper(), "1.0,2.0"), clearance, UUID.randomUUID());
        ExportRequest request = new ExportRequest(List.of(first.getId()), "ALL",
                new ExportRequest.ExportContents(true, true), "PKG",
                new ExportRequest.ExportProtection(true, "SHA256"));
        assertThrows(IllegalStateException.class, () -> service.preview(request));
    }

    private static Project project(UUID id, UUID uid, UUID org, int version,
                                   UUID previous, boolean latest) {
        Project p = new Project();
        p.setId(id); p.setProjectUid(uid); p.setOrganizationId(org);
        p.setVersionNo(version); p.setPreviousProjectId(previous); p.setIsLatestVersion(latest);
        p.setProjectNumber("PRJ-VERSION-123");
        p.setName("Historical Project"); p.setYear(2026);
        p.setStatus(Project.ProjectStatus.APPROVED);
        p.setConfidentialityLevelId(UUID.randomUUID());
        return p;
    }

    private static FileEntity file(UUID projectId, byte[] bytes, String name) throws Exception {
        FileEntity f = new FileEntity();
        f.setId(UUID.randomUUID()); f.setProjectId(projectId); f.setCategoryId(UUID.randomUUID());
        f.setConfidentialityLevelId(UUID.randomUUID());
        f.setOriginalName(name); f.setExtension("txt"); f.setMimeType("text/plain");
        f.setBucketName("test-bucket"); f.setObjectKey("storage/" + f.getId() + ".bin");
        f.setSizeBytes((long)bytes.length);
        f.setChecksumSha256(java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
        f.setStatus("ACTIVE");
        return f;
    }
}
