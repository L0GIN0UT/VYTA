# VYTA

> Офлайн-first дневник калорий и питания для Android: сканер штрихкодов и DataMatrix «Честного знака», распознавание блюд по фото собственной self-hosted vision-моделью.

[English version](README.md) · **Статус:** в разработке

---

## Что такое VYTA

VYTA помогает прийти к цели — сушка, набор или поддержание — отслеживая съеденное относительно дневной нормы калорий и БЖУ, которая подстраивается под реальный тренд веса.

Записать еду — дело нескольких секунд:

- **Отсканировать штрихкод** (EAN/UPC) или **DataMatrix «Честного знака»**.
- **Сфотографировать блюдо** — self-hosted vision-language модель определяет компоненты и примерные граммы, КБЖУ считается по базе продуктов, а вы подтверждаете или правите результат.
- **Найти вручную**, использовать избранное, скопировать вчерашние приёмы пищи, собрать свои рецепты.

Приложение полностью работает офлайн и синхронизируется со своим сервером, когда он доступен. Никаких сторонних LLM API и сервисов Google.

## Возможности MVP

| Область | Возможности |
|---|---|
| Цели | Анкета, BMR по Миффлину-Сан Жеору, темп (кг/нед), норма белка, **еженедельный адаптивный TDEE** по тренду веса и потреблению |
| Дневник | 4 настраиваемых приёма пищи, граммы и бытовые меры, копирование приёма/дня, избранное, рецепты, вода |
| Ввод еды | Сканер штрихкодов и «Честного знака» (офлайн-разбор GS1), Open Food Facts + общий каталог, распознавание этикетки, фото → компоненты → ккал |
| Прогресс | Журнал веса, линия тренда, графики «съедено / норма» |
| Нутриенты | Ккал, белки, жиры, углеводы всегда; клетчатка, сахар, соль — в подробностях (или всегда, по настройке) |
| Аккаунты | Регистрация по инвайту, email + пароль, экспорт данных, полное удаление аккаунта |
| Админка | Раздел в приложении: инвайты, модерация каталога, статус ML-воркера |

Пользовательские истории и критерии приёмки — в [docs/product-spec.md](docs/product-spec.md).

## Архитектура

```mermaid
flowchart LR
    subgraph Phone["Android (Kotlin Multiplatform)"]
        UI[Compose UI] --> Domain[Shared domain]
        Domain --> DB[(SQLDelight)]
        Domain --> Outbox[Sync outbox]
        Scanner[CameraX + ML Kit] --> Domain
    end

    subgraph Server["Домашний сервер (Docker Compose)"]
        API[FastAPI] --> PG[(PostgreSQL<br/>данные + очередь задач)]
        API --> Store[(Хранилище фото)]
        Worker[ML worker] --> PG
        Worker --> VLM[Self-hosted VLM<br/>OpenAI-совместимый API]
    end

    Outbox -- HTTPS --> CF[Cloudflare Tunnel] --> API
    API -. поиск .-> OFF[Open Food Facts]
```

Подробно: [docs/architecture.md](docs/architecture.md) · Решения: [docs/adr/](docs/adr/)

## Стек

- **Клиент:** Kotlin Multiplatform, Compose Multiplatform (Material 3), SQLDelight, Ktor Client, Koin, CameraX, ML Kit Barcode Scanning, WorkManager. Сначала Android, iOS — в роадмапе.
- **Бэкенд:** Python, FastAPI, SQLAlchemy 2, Alembic, PostgreSQL (он же очередь задач).
- **ML:** Python-воркер, открытая vision-language модель за OpenAI-совместимым эндпоинтом (vLLM / llama.cpp / Ollama). Модель выбирается воспроизводимым бенчмарком ([docs/ml/benchmark-plan.md](docs/ml/benchmark-plan.md)).
- **Инфраструктура:** Docker Compose, Cloudflare Tunnel, GitHub Actions (CI + подписанные APK-релизы).

## Структура репозитория (план)

```
apps/android/        проект Kotlin Multiplatform
  shared/            домен, данные, синк, схема SQLDelight
  androidApp/        Android-приложение (Compose UI, камера, WorkManager)
backend/             сервис FastAPI, миграции Alembic
ml-worker/           воркер распознавания фото + бенчмарк
infra/               docker compose, cloudflared, скрипты бэкапа
docs/                спека, архитектура, ADR, роадмап
```

## Роадмап

1. Спека и архитектура ✅ → инструменты разработки → каркас монорепо + CI → дизайн-система
2. Вертикальные срезы: авторизация → цели → дневник → синк → сканер → вес и адаптивный TDEE → распознавание фото → админка → экспорт/бэкапы → релиз
3. v1.1 Health Connect · v2 self-hosted AI-ассистент (планы тренировок, блюда из продуктовой корзины) · v3 iOS

Полный план: [docs/roadmap.md](docs/roadmap.md)

## Лицензия

Copyright © 2026. Все права защищены. Исходный код опубликован только для портфолио; права на использование, копирование, изменение и распространение не предоставляются.
