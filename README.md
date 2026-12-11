# Studio Asset & Build Pipeline Tool

Внутренний инструмент игровой студии для автоматической валидации игровых ассетов,
контроля графа зависимостей и планирования очереди инкрементальной сборки.

## Структура проекта

- `python_impl/` — процедурная реализация на Python 3.12+ и тесты `pytest`
- `java_impl/` — объектно-ориентированная реализация на Java 21 и тесты `JUnit 5`
- `db/migrations/` — физическая модель данных для СУБД PostgreSQL (DDL)
- `docs/architecture/` — диаграммы BPMN 2.0, ER, блок-схемы алгоритмов и UML
- `.github/workflows/ci.yml` — конфигурация CI (flake8, black, pytest, Checkstyle, JUnit)

## Быстрый старт

### Python

    python python_impl/pipeline.py
    pytest
    flake8 python_impl

### Java (требуется JDK 21 и Maven)

    cd java_impl
    mvn test checkstyle:check
