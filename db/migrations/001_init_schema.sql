-- Пользовательские перечисления
CREATE TYPE user_role_enum AS ENUM ('artist', 'designer', 'tools_dev', 'qa');
CREATE TYPE asset_status_enum AS ENUM ('draft', 'valid', 'rejected', 'archived');
CREATE TYPE dependency_type_enum AS ENUM ('hard', 'soft');
CREATE TYPE issue_severity_enum AS ENUM ('warning', 'error');
CREATE TYPE task_status_enum AS ENUM ('queued', 'processing', 'completed', 'failed');

-- 1. Сотрудники игровой студии
CREATE TABLE studio_users (
    user_id     BIGSERIAL PRIMARY KEY,
    username    VARCHAR(64)  NOT NULL UNIQUE,
    full_name   VARCHAR(128) NOT NULL,
    role        user_role_enum NOT NULL,
    email       VARCHAR(128) NOT NULL UNIQUE,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- 2. Игровые проекты студии
CREATE TABLE game_projects (
    project_id   BIGSERIAL PRIMARY KEY,
    project_code VARCHAR(32)  NOT NULL UNIQUE,
    title        VARCHAR(128) NOT NULL,
    engine_name  VARCHAR(64)  NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- 3. Справочник категорий ассетов и глобальных ограничений
CREATE TABLE asset_categories (
    category_id        SMALLSERIAL PRIMARY KEY,
    category_code      VARCHAR(32) NOT NULL UNIQUE,
    title              VARCHAR(64) NOT NULL,
    max_size_bytes     BIGINT      NOT NULL CHECK (max_size_bytes > 0),
    allowed_extensions TEXT[]      NOT NULL
);

-- 4. Реестр игровых ассетов
CREATE TABLE assets (
    asset_id       VARCHAR(64) PRIMARY KEY,
    project_id     BIGINT      NOT NULL REFERENCES game_projects(project_id) ON DELETE CASCADE,
    category_id    SMALLINT    NOT NULL REFERENCES asset_categories(category_id) ON DELETE RESTRICT,
    author_id      BIGINT      NOT NULL REFERENCES studio_users(user_id) ON DELETE RESTRICT,
    asset_name     VARCHAR(64) NOT NULL CHECK (asset_name ~ '^[a-z][a-z0-9_]{2,63}$'),
    file_extension VARCHAR(16) NOT NULL,
    storage_path   TEXT        NOT NULL,
    current_status asset_status_enum NOT NULL DEFAULT 'draft',
    priority_level SMALLINT    NOT NULL DEFAULT 2 CHECK (priority_level BETWEEN 1 AND 4),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (project_id, asset_name, file_extension)
);

-- 5. Версии ассетов и их технические метаданные
CREATE TABLE asset_versions (
    version_id      BIGSERIAL PRIMARY KEY,
    asset_id        VARCHAR(64) NOT NULL REFERENCES assets(asset_id) ON DELETE CASCADE,
    version_number  INTEGER     NOT NULL CHECK (version_number > 0),
    file_size_bytes BIGINT      NOT NULL CHECK (file_size_bytes > 0),
    sha256_hash     CHAR(64)    NOT NULL,
    metadata_json   JSONB       NOT NULL DEFAULT '{}'::jsonb,
    committed_by    BIGINT      NOT NULL REFERENCES studio_users(user_id) ON DELETE RESTRICT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (asset_id, version_number)
);

-- 6. Граф зависимостей между ассетами
CREATE TABLE asset_dependencies (
    parent_asset_id     VARCHAR(64) NOT NULL REFERENCES assets(asset_id) ON DELETE CASCADE,
    dependency_asset_id VARCHAR(64) NOT NULL REFERENCES assets(asset_id) ON DELETE RESTRICT,
    dependency_type     dependency_type_enum NOT NULL DEFAULT 'hard',
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (parent_asset_id, dependency_asset_id),
    CHECK (parent_asset_id <> dependency_asset_id)
);

-- 7. Запуски валидации конвейера
CREATE TABLE validation_runs (
    run_id        BIGSERIAL PRIMARY KEY,
    project_id    BIGINT      NOT NULL REFERENCES game_projects(project_id) ON DELETE CASCADE,
    triggered_by  BIGINT      NOT NULL REFERENCES studio_users(user_id) ON DELETE RESTRICT,
    total_assets  INTEGER     NOT NULL DEFAULT 0 CHECK (total_assets >= 0),
    passed_assets INTEGER     NOT NULL DEFAULT 0 CHECK (passed_assets >= 0),
    failed_assets INTEGER     NOT NULL DEFAULT 0 CHECK (failed_assets >= 0),
    run_status    VARCHAR(32) NOT NULL,
    started_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    finished_at   TIMESTAMPTZ
);

-- 8. Протокол выявленных ошибок и предупреждений
CREATE TABLE validation_issues (
    issue_id    BIGSERIAL PRIMARY KEY,
    run_id      BIGINT      NOT NULL REFERENCES validation_runs(run_id) ON DELETE CASCADE,
    version_id  BIGINT      NOT NULL REFERENCES asset_versions(version_id) ON DELETE CASCADE,
    issue_code  VARCHAR(64) NOT NULL,
    severity    issue_severity_enum NOT NULL,
    description TEXT        NOT NULL,
    detected_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 9. Очередь задач на пересборку
CREATE TABLE build_queue_tasks (
    task_id         BIGSERIAL PRIMARY KEY,
    run_id          BIGINT   NOT NULL REFERENCES validation_runs(run_id) ON DELETE CASCADE,
    version_id      BIGINT   NOT NULL REFERENCES asset_versions(version_id) ON DELETE CASCADE,
    build_order_pos INTEGER  NOT NULL CHECK (build_order_pos >= 0),
    priority_score  SMALLINT NOT NULL CHECK (priority_score BETWEEN 1 AND 4),
    task_status     task_status_enum NOT NULL DEFAULT 'queued',
    queued_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at    TIMESTAMPTZ
);

-- Индексы для ускорения поиска дубликатов, обхода графа и выборки очереди
CREATE INDEX idx_asset_versions_sha256 ON asset_versions (sha256_hash);
CREATE INDEX idx_asset_versions_meta_gin ON asset_versions USING GIN (metadata_json);
CREATE INDEX idx_assets_project_status ON assets (project_id, current_status);
CREATE INDEX idx_deps_dependency_id ON asset_dependencies (dependency_asset_id);
CREATE INDEX idx_build_queue_active
    ON build_queue_tasks (priority_score DESC, build_order_pos ASC)
    WHERE task_status = 'queued';
