package com.studio.pipeline;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Категория игрового ассета. */
enum AssetCategory {
    TEXTURE, MESH, AUDIO, LOCALIZATION
}

/** Приоритет постановки ассета в очередь сборки. */
enum BuildPriority {
    LOW(1), MEDIUM(2), HIGH(3), CRITICAL(4);

    private final int weight;

    BuildPriority(int weight) {
        this.weight = weight;
    }

    public int getWeight() {
        return weight;
    }
}

/** Уровень критичности обнаруженной проблемы. */
enum Severity {
    WARNING, ERROR
}

/** Интерфейс объекта, подлежащего валидации. */
interface AssetValidator {
    List<ValidationIssue> validate();
}

/** Интерфейс генератора отчётов конвейера сборки. */
interface PipelineReporter {
    String formatReport(ValidationReport report);
}

/** Запись об ошибке или предупреждении валидации. */
final class ValidationIssue {
    private final String assetId;
    private final String code;
    private final Severity severity;
    private final String message;

    public ValidationIssue(String assetId, String code, Severity severity, String message) {
        this.assetId = Objects.requireNonNull(assetId);
        this.code = Objects.requireNonNull(code);
        this.severity = Objects.requireNonNull(severity);
        this.message = Objects.requireNonNull(message);
    }

    public String getAssetId() {
        return assetId;
    }

    public String getCode() {
        return code;
    }

    public Severity getSeverity() {
        return severity;
    }

    public String getMessage() {
        return message;
    }

    @Override
    public String toString() {
        return String.format("[%s] %s (%s): %s", severity, assetId, code, message);
    }
}

/** Абстрактный базовый класс игрового ассета. */
abstract class GameAsset implements AssetValidator {
    private static final Pattern NAME_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{2,63}$");
    private static final long MAX_FILE_SIZE_BYTES = 536_870_912L;
    private static final int MIN_HASH_LENGTH = 8;

    private final String id;
    private final String name;
    private final String extension;
    private final long fileSizeBytes;
    private final String sha256Hash;
    private final BuildPriority priority;
    private final Set<String> dependencies;

    protected GameAsset(
            String id,
            String name,
            String extension,
            long fileSizeBytes,
            String sha256Hash,
            BuildPriority priority,
            Set<String> dependencies) {
        this.id = Objects.requireNonNull(id);
        this.name = Objects.requireNonNull(name);
        this.extension = Objects.requireNonNull(extension).toLowerCase(Locale.ROOT);
        this.fileSizeBytes = fileSizeBytes;
        this.sha256Hash = Objects.requireNonNull(sha256Hash).trim();
        this.priority = Objects.requireNonNull(priority);
        this.dependencies = dependencies == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new HashSet<>(dependencies));
    }

    @Override
    public final List<ValidationIssue> validate() {
        List<ValidationIssue> issues = new ArrayList<>();
        if (!NAME_PATTERN.matcher(name).matches()) {
            issues.add(new ValidationIssue(
                    id, "INVALID_NAME", Severity.ERROR,
                    "Имя '" + name + "' нарушает конвенцию студии."));
        }
        if (fileSizeBytes <= 0 || fileSizeBytes > MAX_FILE_SIZE_BYTES) {
            issues.add(new ValidationIssue(
                    id, "INVALID_FILE_SIZE", Severity.ERROR,
                    "Недопустимый размер файла: " + fileSizeBytes));
        }
        if (sha256Hash.length() < MIN_HASH_LENGTH) {
            issues.add(new ValidationIssue(
                    id, "MISSING_HASH", Severity.ERROR,
                    "Отсутствует корректный хэш SHA-256."));
        }
        issues.addAll(validateSpecific());
        return issues;
    }

    protected abstract List<ValidationIssue> validateSpecific();

    public abstract AssetCategory getCategory();

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getExtension() {
        return extension;
    }

    public long getFileSizeBytes() {
        return fileSizeBytes;
    }

    public String getSha256Hash() {
        return sha256Hash;
    }

    public BuildPriority getPriority() {
        return priority;
    }

    public Set<String> getDependencies() {
        return dependencies;
    }
}

/** Текстурный ассет. */
final class TextureAsset extends GameAsset {
    private static final Set<String> ALLOWED_EXT = Set.of(".png", ".tga", ".dds", ".exr");
    private static final int MAX_DIMENSION = 4096;

    private final int width;
    private final int height;

    public TextureAsset(
            String id, String name, String extension, long fileSizeBytes,
            String sha256Hash, BuildPriority priority, Set<String> dependencies,
            int width, int height) {
        super(id, name, extension, fileSizeBytes, sha256Hash, priority, dependencies);
        this.width = width;
        this.height = height;
    }

    @Override
    protected List<ValidationIssue> validateSpecific() {
        List<ValidationIssue> issues = new ArrayList<>();
        if (!ALLOWED_EXT.contains(getExtension())) {
            issues.add(new ValidationIssue(
                    getId(), "UNSUPPORTED_EXTENSION", Severity.ERROR,
                    "Неподдерживаемое расширение текстуры: " + getExtension()));
        }
        if (!isPowerOfTwo(width) || !isPowerOfTwo(height)) {
            issues.add(new ValidationIssue(
                    getId(), "NON_POT_TEXTURE", Severity.ERROR,
                    "Размеры " + width + "x" + height + " не кратны степени двойки."));
        }
        if (width > MAX_DIMENSION || height > MAX_DIMENSION) {
            issues.add(new ValidationIssue(
                    getId(), "TEXTURE_TOO_LARGE", Severity.ERROR,
                    "Превышен предел " + MAX_DIMENSION + "px."));
        }
        return issues;
    }

    private static boolean isPowerOfTwo(int value) {
        return value > 0 && (value & (value - 1)) == 0;
    }

    @Override
    public AssetCategory getCategory() {
        return AssetCategory.TEXTURE;
    }
}

/** 3D-модель (меш). */
final class MeshAsset extends GameAsset {
    private static final Set<String> ALLOWED_EXT = Set.of(".fbx", ".obj", ".gltf", ".glb");
    private static final int MAX_TRIANGLES = 150_000;

    private final int triangleCount;
    private final int lodCount;

    public MeshAsset(
            String id, String name, String extension, long fileSizeBytes,
            String sha256Hash, BuildPriority priority, Set<String> dependencies,
            int triangleCount, int lodCount) {
        super(id, name, extension, fileSizeBytes, sha256Hash, priority, dependencies);
        this.triangleCount = triangleCount;
        this.lodCount = lodCount;
    }

    @Override
    protected List<ValidationIssue> validateSpecific() {
        List<ValidationIssue> issues = new ArrayList<>();
        if (!ALLOWED_EXT.contains(getExtension())) {
            issues.add(new ValidationIssue(
                    getId(), "UNSUPPORTED_EXTENSION", Severity.ERROR,
                    "Неподдерживаемый формат 3D-модели: " + getExtension()));
        }
        if (triangleCount <= 0 || triangleCount > MAX_TRIANGLES) {
            issues.add(new ValidationIssue(
                    getId(), "TRIANGLE_BUDGET_EXCEEDED", Severity.ERROR,
                    "Число полигонов вне лимита 1.." + MAX_TRIANGLES));
        }
        if (lodCount < 1) {
            issues.add(new ValidationIssue(
                    getId(), "MISSING_LOD", Severity.ERROR,
                    "Требуется минимум один LOD-уровень."));
        }
        return issues;
    }

    @Override
    public AssetCategory getCategory() {
        return AssetCategory.MESH;
    }
}

/** Аудиоассет. */
final class AudioAsset extends GameAsset {
    private static final Set<String> ALLOWED_EXT = Set.of(".wav", ".ogg");
    private static final Set<Integer> ALLOWED_RATES = Set.of(44100, 48000);
    private static final double MAX_DURATION_SEC = 600.0;

    private final int sampleRate;
    private final double durationSeconds;

    public AudioAsset(
            String id, String name, String extension, long fileSizeBytes,
            String sha256Hash, BuildPriority priority, Set<String> dependencies,
            int sampleRate, double durationSeconds) {
        super(id, name, extension, fileSizeBytes, sha256Hash, priority, dependencies);
        this.sampleRate = sampleRate;
        this.durationSeconds = durationSeconds;
    }

    @Override
    protected List<ValidationIssue> validateSpecific() {
        List<ValidationIssue> issues = new ArrayList<>();
        if (!ALLOWED_EXT.contains(getExtension())) {
            issues.add(new ValidationIssue(
                    getId(), "UNSUPPORTED_EXTENSION", Severity.ERROR,
                    "Неподдерживаемый формат аудио: " + getExtension()));
        }
        if (!ALLOWED_RATES.contains(sampleRate)) {
            issues.add(new ValidationIssue(
                    getId(), "INVALID_SAMPLE_RATE", Severity.ERROR,
                    "Неподдерживаемая частота: " + sampleRate));
        }
        if (durationSeconds <= 0.0 || durationSeconds > MAX_DURATION_SEC) {
            issues.add(new ValidationIssue(
                    getId(), "AUDIO_TOO_LONG", Severity.ERROR,
                    "Длительность аудио вне допустимого интервала."));
        }
        return issues;
    }

    @Override
    public AssetCategory getCategory() {
        return AssetCategory.AUDIO;
    }
}

/** Файл локализации. */
final class LocalizationAsset extends GameAsset {
    private static final Set<String> ALLOWED_EXT = Set.of(".json", ".csv");
    private static final Set<String> REQUIRED_LOCALES = Set.of("ru", "en");

    private final Set<String> locales;
    private final int missingKeysCount;

    public LocalizationAsset(
            String id, String name, String extension, long fileSizeBytes,
            String sha256Hash, BuildPriority priority, Set<String> dependencies,
            Set<String> locales, int missingKeysCount) {
        super(id, name, extension, fileSizeBytes, sha256Hash, priority, dependencies);
        Set<String> normalized = new HashSet<>();
        if (locales != null) {
            for (String loc : locales) {
                normalized.add(loc.toLowerCase(Locale.ROOT));
            }
        }
        this.locales = Collections.unmodifiableSet(normalized);
        this.missingKeysCount = missingKeysCount;
    }

    @Override
    protected List<ValidationIssue> validateSpecific() {
        List<ValidationIssue> issues = new ArrayList<>();
        if (!ALLOWED_EXT.contains(getExtension())) {
            issues.add(new ValidationIssue(
                    getId(), "UNSUPPORTED_EXTENSION", Severity.ERROR,
                    "Неподдерживаемый формат локализации: " + getExtension()));
        }
        if (!locales.containsAll(REQUIRED_LOCALES)) {
            issues.add(new ValidationIssue(
                    getId(), "MISSING_LOCALES", Severity.ERROR,
                    "Отсутствуют обязательные локали (ru, en)."));
        }
        if (missingKeysCount > 0) {
            issues.add(new ValidationIssue(
                    getId(), "INCOMPLETE_TRANSLATION", Severity.WARNING,
                    "Количество непереведённых ключей: " + missingKeysCount));
        }
        return issues;
    }

    @Override
    public AssetCategory getCategory() {
        return AssetCategory.LOCALIZATION;
    }
}

/** Результат анализа графа зависимостей. */
final class GraphAnalysisResult {
    private final List<String> cleanBuildOrder;
    private final Set<String> blockedIds;
    private final Map<String, Set<String>> adjacency;
    private final List<ValidationIssue> issues;

    public GraphAnalysisResult(
            List<String> cleanBuildOrder,
            Set<String> blockedIds,
            Map<String, Set<String>> adjacency,
            List<ValidationIssue> issues) {
        this.cleanBuildOrder = Collections.unmodifiableList(cleanBuildOrder);
        this.blockedIds = Collections.unmodifiableSet(blockedIds);
        this.adjacency = Collections.unmodifiableMap(adjacency);
        this.issues = Collections.unmodifiableList(issues);
    }

    public List<String> getCleanBuildOrder() {
        return cleanBuildOrder;
    }

    public Set<String> getBlockedIds() {
        return blockedIds;
    }

    public Map<String, Set<String>> getAdjacency() {
        return adjacency;
    }

    public List<ValidationIssue> getIssues() {
        return issues;
    }
}

/** Процессор графа зависимостей (алгоритм Кана и BFS). */
final class DependencyGraphProcessor {

    public GraphAnalysisResult analyze(
            Set<String> allAssetIds,
            Map<String, GameAsset> validAssets,
            Set<String> invalidIds) {
        Map<String, Set<String>> adjacency = new HashMap<>();
        Map<String, Integer> inDegree = new HashMap<>();
        List<ValidationIssue> issues = new ArrayList<>();
        Set<String> blockedIds = new HashSet<>();

        for (String id : validAssets.keySet()) {
            adjacency.put(id, new TreeSet<>());
            inDegree.put(id, 0);
        }

        for (Map.Entry<String, GameAsset> entry : validAssets.entrySet()) {
            String assetId = entry.getKey();
            for (String depId : entry.getValue().getDependencies()) {
                if (assetId.equals(depId)) {
                    issues.add(new ValidationIssue(
                            assetId, "SELF_DEPENDENCY", Severity.ERROR,
                            "Обнаружена самозависимость."));
                    blockedIds.add(assetId);
                } else if (!allAssetIds.contains(depId)) {
                    issues.add(new ValidationIssue(
                            assetId, "BROKEN_DEPENDENCY", Severity.ERROR,
                            "Битая ссылка на отсутствующий ассет '" + depId + "'."));
                    blockedIds.add(assetId);
                } else if (invalidIds.contains(depId)) {
                    issues.add(new ValidationIssue(
                            assetId, "INVALID_DEPENDENCY", Severity.ERROR,
                            "Зависимость '" + depId + "' невалидна."));
                    blockedIds.add(assetId);
                } else {
                    adjacency.get(depId).add(assetId);
                    inDegree.put(assetId, inDegree.get(assetId) + 1);
                }
            }
        }

        TreeSet<String> ready = new TreeSet<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                ready.add(entry.getKey());
            }
        }

        List<String> topoOrder = new ArrayList<>();
        while (!ready.isEmpty()) {
            String current = ready.pollFirst();
            topoOrder.add(current);
            for (String dependent : adjacency.get(current)) {
                int nextDegree = inDegree.get(dependent) - 1;
                inDegree.put(dependent, nextDegree);
                if (nextDegree == 0) {
                    ready.add(dependent);
                }
            }
        }

        for (String id : validAssets.keySet()) {
            if (!topoOrder.contains(id)) {
                issues.add(new ValidationIssue(
                        id, "CYCLIC_DEPENDENCY", Severity.ERROR,
                        "Циклическая зависимость в графе."));
                blockedIds.add(id);
            }
        }

        List<String> cleanOrder = new ArrayList<>();
        for (String id : topoOrder) {
            if (!blockedIds.contains(id)) {
                cleanOrder.add(id);
            }
        }
        return new GraphAnalysisResult(cleanOrder, blockedIds, adjacency, issues);
    }

    public Set<String> collectAffected(
            Set<String> changedIds,
            Map<String, GameAsset> validAssets,
            Set<String> blockedIds,
            Map<String, Set<String>> adjacency) {
        Set<String> dirty = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();

        for (String id : changedIds) {
            if (validAssets.containsKey(id) && !blockedIds.contains(id)) {
                queue.addLast(id);
            }
        }

        while (!queue.isEmpty()) {
            String current = queue.pollFirst();
            if (!dirty.add(current)) {
                continue;
            }
            for (String dependent : adjacency.getOrDefault(current, Collections.emptySet())) {
                if (!blockedIds.contains(dependent) && !dirty.contains(dependent)) {
                    queue.addLast(dependent);
                }
            }
        }
        return dirty;
    }
}

/** Итоговый отчёт работы конвейера. */
final class ValidationReport {
    private final int totalAssets;
    private final int acceptedCount;
    private final int rejectedCount;
    private final List<ValidationIssue> issues;
    private final List<String> buildOrder;
    private final List<GameAsset> prioritizedQueue;

    public ValidationReport(
            int totalAssets,
            int acceptedCount,
            int rejectedCount,
            List<ValidationIssue> issues,
            List<String> buildOrder,
            List<GameAsset> prioritizedQueue) {
        this.totalAssets = totalAssets;
        this.acceptedCount = acceptedCount;
        this.rejectedCount = rejectedCount;
        this.issues = Collections.unmodifiableList(issues);
        this.buildOrder = Collections.unmodifiableList(buildOrder);
        this.prioritizedQueue = Collections.unmodifiableList(prioritizedQueue);
    }

    public int getTotalAssets() {
        return totalAssets;
    }

    public int getAcceptedCount() {
        return acceptedCount;
    }

    public int getRejectedCount() {
        return rejectedCount;
    }

    public List<ValidationIssue> getIssues() {
        return issues;
    }

    public List<String> getBuildOrder() {
        return buildOrder;
    }

    public List<GameAsset> getPrioritizedQueue() {
        return prioritizedQueue;
    }
}

/** Сервис оркестрации валидации ассетов и планирования сборки. */
final class AssetPipelineService {
    private final DependencyGraphProcessor graphProcessor;

    public AssetPipelineService(DependencyGraphProcessor graphProcessor) {
        this.graphProcessor = Objects.requireNonNull(graphProcessor);
    }

    public ValidationReport execute(List<GameAsset> assets, Set<String> changedIds) {
        Set<String> allIds = new HashSet<>();
        Map<String, GameAsset> validAssets = new LinkedHashMap<>();
        Set<String> invalidIds = new HashSet<>();
        List<ValidationIssue> allIssues = new ArrayList<>();
        Map<String, String> seenHashes = new HashMap<>();

        for (GameAsset asset : assets) {
            allIds.add(asset.getId());
        }

        for (GameAsset asset : assets) {
            List<ValidationIssue> assetIssues = asset.validate();
            String hash = asset.getSha256Hash();
            if (hash.length() >= 8) {
                String originalId = seenHashes.putIfAbsent(hash, asset.getId());
                if (originalId != null) {
                    assetIssues.add(new ValidationIssue(
                            asset.getId(), "DUPLICATE_CONTENT", Severity.WARNING,
                            "Дубликат содержимого с '" + originalId + "'."));
                }
            }
            allIssues.addAll(assetIssues);
            boolean hasError = assetIssues.stream()
                    .anyMatch(issue -> issue.getSeverity() == Severity.ERROR);
            if (hasError) {
                invalidIds.add(asset.getId());
            } else {
                validAssets.put(asset.getId(), asset);
            }
        }

        GraphAnalysisResult graphResult =
                graphProcessor.analyze(allIds, validAssets, invalidIds);
        allIssues.addAll(graphResult.getIssues());

        Set<String> dirtyIds = graphProcessor.collectAffected(
                changedIds, validAssets,
                graphResult.getBlockedIds(), graphResult.getAdjacency());

        Map<String, Integer> topoRank = new HashMap<>();
        List<String> cleanOrder = graphResult.getCleanBuildOrder();
        for (int i = 0; i < cleanOrder.size(); i++) {
            topoRank.put(cleanOrder.get(i), i);
        }

        List<GameAsset> queue = new ArrayList<>();
        for (String id : dirtyIds) {
            queue.add(validAssets.get(id));
        }

        queue.sort(Comparator
                .comparingInt((GameAsset a) -> a.getPriority().getWeight()).reversed()
                .thenComparing(
                        (GameAsset a) -> graphResult.getAdjacency()
                                .getOrDefault(a.getId(), Collections.emptySet()).size(),
                        Comparator.reverseOrder())
                .thenComparingLong(GameAsset::getFileSizeBytes)
                .thenComparingInt(a -> topoRank.getOrDefault(a.getId(), 0))
                .thenComparing(GameAsset::getId));

        int rejected = invalidIds.size() + graphResult.getBlockedIds().size();
        return new ValidationReport(
                assets.size(), cleanOrder.size(), rejected,
                allIssues, cleanOrder, queue);
    }
}

/** Текстовый форматтер отчётов. */
final class ConsolePipelineReporter implements PipelineReporter {
    @Override
    public String formatReport(ValidationReport report) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(
                "Всего: %d | Принято: %d | Отклонено: %d%n",
                report.getTotalAssets(),
                report.getAcceptedCount(),
                report.getRejectedCount()));
        sb.append("Порядок сборки: ").append(report.getBuildOrder()).append('\n');
        sb.append("Очередь пересборки: ");
        List<String> qIds = new ArrayList<>();
        for (GameAsset asset : report.getPrioritizedQueue()) {
            qIds.add(asset.getId());
        }
        sb.append(qIds).append('\n');
        for (ValidationIssue issue : report.getIssues()) {
            sb.append(" - ").append(issue).append('\n');
        }
        return sb.toString();
    }
}

/** Точка входа демонстрационного сценария. */
public class Main {
    public static void main(String[] args) {
        List<GameAsset> assets = List.of(
                new TextureAsset(
                        "tex_hero_albedo", "tex_hero_albedo", ".png", 4_194_304L,
                        "a1b2c3d4e5f60001", BuildPriority.HIGH, Set.of(), 2048, 2048),
                new MeshAsset(
                        "mesh_hero_rig", "mesh_hero_rig", ".fbx", 12_582_912L,
                        "a1b2c3d4e5f60002", BuildPriority.CRITICAL,
                        Set.of("tex_hero_albedo"), 48_000, 3),
                new LocalizationAsset(
                        "loc_main_ui", "loc_main_ui", ".json", 245_760L,
                        "a1b2c3d4e5f60003", BuildPriority.MEDIUM,
                        Set.of(), Set.of("ru", "en", "de"), 0),
                new TextureAsset(
                        "tex_broken_ui", "BadTextureName!", ".png", 1_024_000L,
                        "a1b2c3d4e5f60004", BuildPriority.LOW, Set.of(), 1920, 1080)
        );

        AssetPipelineService service =
                new AssetPipelineService(new DependencyGraphProcessor());
        ValidationReport report = service.execute(assets, Set.of("tex_hero_albedo"));
        PipelineReporter reporter = new ConsolePipelineReporter();
        System.out.println(reporter.formatReport(report));
    }
}
