package com.centralArchiveSystem.Archive.import_.package_.export.export;

import com.centralArchiveSystem.Archive.project.project.Project;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ExportLayout {
    private record Version(String id, String family, int number, String name, String reference) {
        String folderName() {
            return ExportFileName.leaf(name == null || name.isBlank() ? "مشروع" : name);
        }
    }

    private record Directory(String name, int version) {}

    private final Map<String, Directory> directories = new HashMap<>();

    static ExportLayout forProjects(List<Project> projects) {
        return new ExportLayout(projects.stream().map(p -> new Version(p.getId().toString(),
                p.getProjectUid() == null ? p.getId().toString() : p.getProjectUid().toString(),
                p.getVersionNo() == null ? 1 : p.getVersionNo(), p.getName(),
                reference(p.getProjectCode(), p.getProjectNumber()))).toList());
    }

    static ExportLayout forManifest(JsonNode projects) {
        List<Version> versions = new ArrayList<>();
        for (JsonNode p : projects) {
            String id = p.path("project_id").asText();
            versions.add(new Version(id, p.path("project_uid").asText(id), p.path("version_no").asInt(1),
                    p.path("name").asText(null), reference(p.path("project_code").asText(null),
                    p.path("project_number").asText(null))));
        }
        return new ExportLayout(versions);
    }

    private static String reference(String code, String number) {
        return code == null || code.isBlank() ? number : code;
    }

    private ExportLayout(List<Version> versions) {
        Map<String, Version> latest = new LinkedHashMap<>();
        for (Version v : versions) {
            latest.merge(v.family(), v, (a, b) -> a.number() >= b.number() ? a : b);
        }
        Map<String, Integer> titleCounts = new HashMap<>();
        for (Version v : latest.values()) {
            titleCounts.merge(ExportFileName.comparisonKey(v.folderName()), 1, Integer::sum);
        }
        Map<String, String> folders = new HashMap<>();
        Set<String> used = new HashSet<>(titleCounts.keySet());
        for (Version v : latest.values()) {
            String folder = v.folderName();
            if (titleCounts.get(ExportFileName.comparisonKey(folder)) > 1) {
                String base = folder;
                if (v.reference() != null && !v.reference().isBlank()) {
                    base = ExportFileName.withSuffix(folder, " (" + ExportFileName.leaf(v.reference()) + ")");
                }
                folder = base;
                int index = 2;
                while (!used.add(ExportFileName.comparisonKey(folder))) {
                    folder = ExportFileName.withSuffix(base, " (" + index++ + ")");
                }
            }
            folders.put(v.family(), folder);
        }
        for (Version v : versions) {
            directories.put(v.id(), new Directory(folders.get(v.family()), v.number()));
        }
    }

    VersionFiles files(String projectId) {
        return new VersionFiles(directories.get(projectId));
    }

    static final class VersionFiles {
        private final String directory;
        final int version;
        private final Map<String, Integer> occurrences = new HashMap<>();

        private VersionFiles(Directory folder) {
            version = folder.version();
            directory = folder.name() + "/version-" + version;
        }

        String next(String originalName) {
            String name = ExportFileName.leaf(originalName);
            int occurrence = occurrences.merge(ExportFileName.comparisonKey(name), 1, Integer::sum);
            // A sibling of the version directory cannot collide with a document named "duplicates".
            String parent = occurrence == 1 ? directory : directory + "-copy-" + occurrence;
            return parent + "/" + name;
        }
    }
}
