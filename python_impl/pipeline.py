"""Процедурный модуль валидации игровых ассетов и планирования очереди сборки."""

from collections import deque
import re
from typing import Any

NAME_PATTERN = re.compile(r"^[a-z][a-z0-9_]{2,63}$")
MAX_FILE_SIZE_BYTES = 536_870_912  # 512 МБ
MAX_TEXTURE_DIM = 4096
MAX_MESH_TRIANGLES = 150_000
MAX_AUDIO_DURATION_SEC = 600.0
ALLOWED_AUDIO_RATES = {44100, 48000}
REQUIRED_LOCALES = {"ru", "en"}

CATEGORY_EXTENSIONS: dict[str, set[str]] = {
    "texture": {".png", ".tga", ".dds", ".exr"},
    "mesh": {".fbx", ".obj", ".gltf", ".glb"},
    "audio": {".wav", ".ogg"},
    "localization": {".json", ".csv"},
}

PRIORITY_WEIGHTS: dict[str, int] = {
    "low": 1,
    "medium": 2,
    "high": 3,
    "critical": 4,
}


def is_power_of_two(value: int) -> bool:
    """Проверяет, является ли положительное целое число степенью двойки."""
    return value > 0 and (value & (value - 1)) == 0


def make_issue(
    asset_id: str,
    code: str,
    severity: str,
    message: str,
) -> dict[str, str]:
    """Создаёт словарь описания дефекта валидации."""
    return {
        "asset_id": asset_id,
        "code": code,
        "severity": severity,
        "message": message,
    }


def validate_single_asset(asset: dict[str, Any]) -> list[dict[str, str]]:
    """Выполняет проверку имени, размера, формата и метаданных одного ассета."""
    issues: list[dict[str, str]] = []
    asset_id = str(asset.get("id", ""))
    name = str(asset.get("name", ""))
    category = str(asset.get("category", ""))
    extension = str(asset.get("extension", "")).lower()
    file_size = int(asset.get("file_size_bytes", 0))
    sha256_hash = str(asset.get("sha256", "")).strip()

    if not NAME_PATTERN.match(name):
        issues.append(
            make_issue(
                asset_id,
                "INVALID_NAME",
                "ERROR",
                f"Имя '{name}' не соответствует конвенции студии.",
            )
        )

    if file_size <= 0 or file_size > MAX_FILE_SIZE_BYTES:
        issues.append(
            make_issue(
                asset_id,
                "INVALID_FILE_SIZE",
                "ERROR",
                f"Недопустимый размер файла: {file_size} байт.",
            )
        )

    if len(sha256_hash) < 8:
        issues.append(
            make_issue(
                asset_id,
                "MISSING_HASH",
                "ERROR",
                "Отсутствует корректная контрольная сумма SHA-256.",
            )
        )

    allowed_exts = CATEGORY_EXTENSIONS.get(category)
    if allowed_exts is None:
        issues.append(
            make_issue(
                asset_id,
                "UNKNOWN_CATEGORY",
                "ERROR",
                f"Неизвестная категория ассета: '{category}'.",
            )
        )
        return issues

    if extension not in allowed_exts:
        issues.append(
            make_issue(
                asset_id,
                "UNSUPPORTED_EXTENSION",
                "ERROR",
                f"Расширение '{extension}' не подходит для '{category}'.",
            )
        )

    if category == "texture":
        width = int(asset.get("width", 0))
        height = int(asset.get("height", 0))
        if not (is_power_of_two(width) and is_power_of_two(height)):
            issues.append(
                make_issue(
                    asset_id,
                    "NON_POT_TEXTURE",
                    "ERROR",
                    f"Размеры {width}x{height} не кратны степени двойки.",
                )
            )
        if width > MAX_TEXTURE_DIM or height > MAX_TEXTURE_DIM:
            issues.append(
                make_issue(
                    asset_id,
                    "TEXTURE_TOO_LARGE",
                    "ERROR",
                    f"Превышено максимальное разрешение {MAX_TEXTURE_DIM}px.",
                )
            )
    elif category == "mesh":
        triangles = int(asset.get("triangle_count", 0))
        lod_count = int(asset.get("lod_count", 0))
        if triangles <= 0 or triangles > MAX_MESH_TRIANGLES:
            issues.append(
                make_issue(
                    asset_id,
                    "TRIANGLE_BUDGET_EXCEEDED",
                    "ERROR",
                    f"Число полигонов ({triangles}) вне 1..{MAX_MESH_TRIANGLES}.",
                )
            )
        if lod_count < 1:
            issues.append(
                make_issue(
                    asset_id,
                    "MISSING_LOD",
                    "ERROR",
                    "У 3D-модели должен быть хотя бы 1 LOD-уровень.",
                )
            )
    elif category == "audio":
        sample_rate = int(asset.get("sample_rate", 0))
        duration = float(asset.get("duration_sec", 0.0))
        if sample_rate not in ALLOWED_AUDIO_RATES:
            issues.append(
                make_issue(
                    asset_id,
                    "INVALID_SAMPLE_RATE",
                    "ERROR",
                    f"Частота {sample_rate} Гц не поддерживается.",
                )
            )
        if duration <= 0.0 or duration > MAX_AUDIO_DURATION_SEC:
            issues.append(
                make_issue(
                    asset_id,
                    "AUDIO_TOO_LONG",
                    "ERROR",
                    f"Длительность аудио ({duration} с) вне пределов.",
                )
            )
    elif category == "localization":
        locales = {str(loc).lower() for loc in asset.get("locales", [])}
        missing_keys = int(asset.get("missing_keys", 0))
        if not REQUIRED_LOCALES.issubset(locales):
            issues.append(
                make_issue(
                    asset_id,
                    "MISSING_LOCALES",
                    "ERROR",
                    "Отсутствуют обязательные локали (ru, en).",
                )
            )
        if missing_keys > 0:
            issues.append(
                make_issue(
                    asset_id,
                    "INCOMPLETE_TRANSLATION",
                    "WARNING",
                    f"Обнаружены непереведённые ключи: {missing_keys} шт.",
                )
            )

    return issues


def validate_asset_batch(
    assets: list[dict[str, Any]],
) -> tuple[dict[str, dict[str, Any]], set[str], list[dict[str, str]]]:
    """Валидирует пакет ассетов и выявляет бинарные дубликаты за O(N)."""
    valid_assets: dict[str, dict[str, Any]] = {}
    invalid_ids: set[str] = set()
    all_issues: list[dict[str, str]] = []
    seen_hashes: dict[str, str] = {}

    for asset in assets:
        asset_id = str(asset.get("id", ""))
        asset_issues = validate_single_asset(asset)

        sha256_hash = str(asset.get("sha256", "")).strip()
        if len(sha256_hash) >= 8:
            if sha256_hash in seen_hashes:
                original_id = seen_hashes[sha256_hash]
                asset_issues.append(
                    make_issue(
                        asset_id,
                        "DUPLICATE_CONTENT",
                        "WARNING",
                        f"Дубликат содержимого с ассетом '{original_id}'.",
                    )
                )
            else:
                seen_hashes[sha256_hash] = asset_id

        all_issues.extend(asset_issues)
        has_error = any(item["severity"] == "ERROR" for item in asset_issues)
        if has_error:
            invalid_ids.add(asset_id)
        else:
            valid_assets[asset_id] = asset

    return valid_assets, invalid_ids, all_issues


def analyze_dependency_graph(
    all_asset_ids: set[str],
    valid_assets: dict[str, dict[str, Any]],
    invalid_ids: set[str],
) -> tuple[list[str], set[str], dict[str, set[str]], list[dict[str, str]]]:
    """Проверяет битые ссылки и строит топологический порядок алгоритмом Кана."""
    adjacency: dict[str, set[str]] = {aid: set() for aid in valid_assets}
    in_degree: dict[str, int] = {aid: 0 for aid in valid_assets}
    graph_issues: list[dict[str, str]] = []
    blocked_ids: set[str] = set()

    for asset_id, asset in valid_assets.items():
        unique_deps = {str(dep) for dep in asset.get("dependencies", [])}
        for dep_id in unique_deps:
            if dep_id == asset_id:
                graph_issues.append(
                    make_issue(
                        asset_id,
                        "SELF_DEPENDENCY",
                        "ERROR",
                        "Ассет не может зависеть сам от себя.",
                    )
                )
                blocked_ids.add(asset_id)
            elif dep_id not in all_asset_ids:
                graph_issues.append(
                    make_issue(
                        asset_id,
                        "BROKEN_DEPENDENCY",
                        "ERROR",
                        f"Отсутствует зависимый ассет '{dep_id}'.",
                    )
                )
                blocked_ids.add(asset_id)
            elif dep_id in invalid_ids:
                graph_issues.append(
                    make_issue(
                        asset_id,
                        "INVALID_DEPENDENCY",
                        "ERROR",
                        f"Зависимость '{dep_id}' не прошла валидацию.",
                    )
                )
                blocked_ids.add(asset_id)
            else:
                adjacency[dep_id].add(asset_id)
                in_degree[asset_id] += 1

    queue: deque[str] = deque(sorted(aid for aid, deg in in_degree.items() if deg == 0))
    build_order: list[str] = []

    while queue:
        current_id = queue.popleft()
        build_order.append(current_id)
        for dependent_id in sorted(adjacency[current_id]):
            in_degree[dependent_id] -= 1
            if in_degree[dependent_id] == 0:
                queue.append(dependent_id)

    cyclic_ids = set(valid_assets.keys()) - set(build_order)
    for asset_id in sorted(cyclic_ids):
        graph_issues.append(
            make_issue(
                asset_id,
                "CYCLIC_DEPENDENCY",
                "ERROR",
                "Обнаружена циклическая цепочка зависимостей.",
            )
        )
        blocked_ids.add(asset_id)

    clean_order = [aid for aid in build_order if aid not in blocked_ids]
    return clean_order, blocked_ids, adjacency, graph_issues


def build_prioritized_queue(
    changed_ids: set[str],
    valid_assets: dict[str, dict[str, Any]],
    blocked_ids: set[str],
    adjacency: dict[str, set[str]],
    clean_order: list[str],
) -> list[dict[str, Any]]:
    """Формирует приоритизированную очередь инкрементальной пересборки."""
    dirty_ids: set[str] = set()
    bfs_queue: deque[str] = deque(
        aid for aid in changed_ids if aid in valid_assets and aid not in blocked_ids
    )

    while bfs_queue:
        current = bfs_queue.popleft()
        if current in dirty_ids:
            continue
        dirty_ids.add(current)
        for dependent_id in adjacency.get(current, set()):
            if dependent_id not in blocked_ids and dependent_id not in dirty_ids:
                bfs_queue.append(dependent_id)

    topo_rank = {aid: idx for idx, aid in enumerate(clean_order)}
    tasks: list[dict[str, Any]] = []

    for asset_id in dirty_ids:
        asset = valid_assets[asset_id]
        priority_str = str(asset.get("priority", "medium")).lower()
        priority_score = PRIORITY_WEIGHTS.get(priority_str, 2)
        downstream_count = len(adjacency.get(asset_id, set()))
        tasks.append(
            {
                "asset_id": asset_id,
                "name": asset["name"],
                "priority": priority_str,
                "priority_score": priority_score,
                "downstream_dependents": downstream_count,
                "file_size_bytes": int(asset["file_size_bytes"]),
                "topo_index": topo_rank.get(asset_id, 0),
            }
        )

    tasks.sort(
        key=lambda item: (
            -item["priority_score"],
            -item["downstream_dependents"],
            item["file_size_bytes"],
            item["topo_index"],
            item["asset_id"],
        )
    )
    return tasks


def run_pipeline(
    assets: list[dict[str, Any]],
    changed_ids: set[str],
) -> dict[str, Any]:
    """Запускает полный конвейер валидации, анализа графа и планирования сборки."""
    all_ids = {str(asset.get("id", "")) for asset in assets}
    valid_assets, invalid_ids, val_issues = validate_asset_batch(assets)
    clean_order, blocked_ids, adjacency, graph_issues = analyze_dependency_graph(
        all_ids, valid_assets, invalid_ids
    )
    build_queue = build_prioritized_queue(
        changed_ids, valid_assets, blocked_ids, adjacency, clean_order
    )
    return {
        "total": len(assets),
        "accepted_count": len(clean_order),
        "rejected_count": len(invalid_ids | blocked_ids),
        "issues": val_issues + graph_issues,
        "build_order": clean_order,
        "build_queue": build_queue,
    }


if __name__ == "__main__":
    sample_assets = [
        {
            "id": "tex_hero_albedo",
            "name": "tex_hero_albedo",
            "category": "texture",
            "extension": ".png",
            "file_size_bytes": 4_194_304,
            "sha256": "a1b2c3d4e5f60001",
            "priority": "high",
            "width": 2048,
            "height": 2048,
            "dependencies": [],
        },
        {
            "id": "mesh_hero_rig",
            "name": "mesh_hero_rig",
            "category": "mesh",
            "extension": ".fbx",
            "file_size_bytes": 12_582_912,
            "sha256": "a1b2c3d4e5f60002",
            "priority": "critical",
            "triangle_count": 48_000,
            "lod_count": 3,
            "dependencies": ["tex_hero_albedo"],
        },
        {
            "id": "loc_main_ui",
            "name": "loc_main_ui",
            "category": "localization",
            "extension": ".json",
            "file_size_bytes": 245_760,
            "sha256": "a1b2c3d4e5f60003",
            "priority": "medium",
            "locales": ["ru", "en", "de"],
            "missing_keys": 0,
            "dependencies": [],
        },
        {
            "id": "tex_broken_ui",
            "name": "BadTextureName!",
            "category": "texture",
            "extension": ".png",
            "file_size_bytes": 1_024_000,
            "sha256": "a1b2c3d4e5f60004",
            "priority": "low",
            "width": 1920,
            "height": 1080,
            "dependencies": [],
        },
    ]

    result = run_pipeline(sample_assets, changed_ids={"tex_hero_albedo"})
    accepted = result["accepted_count"]
    rejected = result["rejected_count"]
    print(f"Принято: {accepted}, отклонено: {rejected}")
    print("Порядок сборки:", result["build_order"])
    print("Очередь пересборки:", result["build_queue"])
    print("Обнаруженные ошибки:", result["issues"])
