package com.studio.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Модульные тесты сервиса валидации и планирования конвейера ассетов. */
class AssetPipelineServiceTest {

    @Test
    void shouldPropagateDirtyFlagAndDetectBrokenLink() {
        List<GameAsset> assets = List.of(
                new TextureAsset(
                        "tex_base", "tex_base", ".png", 1024L,
                        "hash00001", BuildPriority.MEDIUM, Set.of(), 512, 512),
                new MeshAsset(
                        "mesh_prop", "mesh_prop", ".fbx", 2048L,
                        "hash00002", BuildPriority.CRITICAL,
                        Set.of("tex_base"), 5000, 2),
                new MeshAsset(
                        "mesh_broken", "mesh_broken", ".fbx", 2048L,
                        "hash00003", BuildPriority.HIGH,
                        Set.of("missing_tex"), 5000, 1)
        );

        AssetPipelineService service =
                new AssetPipelineService(new DependencyGraphProcessor());
        ValidationReport report = service.execute(assets, Set.of("tex_base"));

        assertEquals(2, report.getAcceptedCount());
        assertEquals(1, report.getRejectedCount());
        assertEquals(List.of("tex_base", "mesh_prop"), report.getBuildOrder());
        assertEquals("mesh_prop", report.getPrioritizedQueue().get(0).getId());
        assertTrue(report.getIssues().stream()
                .anyMatch(i -> "BROKEN_DEPENDENCY".equals(i.getCode())));
    }

    @Test
    void shouldDetectCyclicDependencyAndDuplicateHash() {
        List<GameAsset> assets = List.of(
                new MeshAsset(
                        "mesh_a", "mesh_a", ".fbx", 1024L,
                        "samehash1", BuildPriority.HIGH, Set.of("mesh_b"), 1000, 1),
                new MeshAsset(
                        "mesh_b", "mesh_b", ".fbx", 1024L,
                        "samehash1", BuildPriority.HIGH, Set.of("mesh_a"), 1000, 1)
        );

        AssetPipelineService service =
                new AssetPipelineService(new DependencyGraphProcessor());
        ValidationReport report = service.execute(assets, Set.of("mesh_a"));

        assertEquals(0, report.getAcceptedCount());
        assertTrue(report.getIssues().stream()
                .anyMatch(i -> "CYCLIC_DEPENDENCY".equals(i.getCode())));
        assertTrue(report.getIssues().stream()
                .anyMatch(i -> "DUPLICATE_CONTENT".equals(i.getCode())));
    }
}
