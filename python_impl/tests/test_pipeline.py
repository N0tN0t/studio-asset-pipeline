"""Модульные тесты процедурного конвейера валидации ассетов."""

from pipeline import is_power_of_two, run_pipeline


def test_power_of_two_boundaries():
    """Проверяет граничные случаи определения степени двойки."""
    assert is_power_of_two(1) is True
    assert is_power_of_two(2048) is True
    assert is_power_of_two(0) is False
    assert is_power_of_two(-16) is False
    assert is_power_of_two(1920) is False


def test_cycle_detection_and_duplicate_hash():
    """Проверяет выявление циклов и дубликатов SHA-256."""
    assets = [
        {
            "id": "mesh_a",
            "name": "mesh_a",
            "category": "mesh",
            "extension": ".fbx",
            "file_size_bytes": 1024,
            "sha256": "samehash1",
            "priority": "high",
            "triangle_count": 1000,
            "lod_count": 1,
            "dependencies": ["mesh_b"],
        },
        {
            "id": "mesh_b",
            "name": "mesh_b",
            "category": "mesh",
            "extension": ".fbx",
            "file_size_bytes": 1024,
            "sha256": "samehash1",
            "priority": "high",
            "triangle_count": 1000,
            "lod_count": 1,
            "dependencies": ["mesh_a"],
        },
    ]
    report = run_pipeline(assets, changed_ids={"mesh_a"})
    codes = {issue["code"] for issue in report["issues"]}
    assert "CYCLIC_DEPENDENCY" in codes
    assert "DUPLICATE_CONTENT" in codes
    assert report["accepted_count"] == 0
    assert report["build_queue"] == []


def test_incremental_dirty_propagation_priority():
    """Проверяет каскадную постановку в очередь и сортировку приоритетов."""
    assets = [
        {
            "id": "tex_base",
            "name": "tex_base",
            "category": "texture",
            "extension": ".png",
            "file_size_bytes": 2048,
            "sha256": "hash00001",
            "priority": "medium",
            "width": 512,
            "height": 512,
            "dependencies": [],
        },
        {
            "id": "mesh_low",
            "name": "mesh_low",
            "category": "mesh",
            "extension": ".fbx",
            "file_size_bytes": 4096,
            "sha256": "hash00002",
            "priority": "low",
            "triangle_count": 1000,
            "lod_count": 1,
            "dependencies": ["tex_base"],
        },
        {
            "id": "mesh_crit",
            "name": "mesh_crit",
            "category": "mesh",
            "extension": ".fbx",
            "file_size_bytes": 4096,
            "sha256": "hash00003",
            "priority": "critical",
            "triangle_count": 1000,
            "lod_count": 1,
            "dependencies": ["tex_base"],
        },
    ]
    report = run_pipeline(assets, changed_ids={"tex_base"})
    assert report["accepted_count"] == 3
    queue_ids = [task["asset_id"] for task in report["build_queue"]]
    assert queue_ids[0] == "mesh_crit"
    assert queue_ids[-1] == "mesh_low"
