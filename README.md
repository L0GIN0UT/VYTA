# VYTA

> Offline-first calorie & nutrition diary for Android with barcode, «Честный знак» DataMatrix and photo-based meal recognition powered by a self-hosted vision model.

[Русская версия](README.ru.md) · **Status:** in development

---

## What is VYTA

VYTA helps you reach a nutrition goal — cut, bulk or maintain — by tracking what you eat against a daily calorie and macro target that adapts to your real weight trend.

Logging food should take seconds:

- **Scan a barcode** (EAN/UPC) or the **«Честный знак» DataMatrix** code found on Russian products.
- **Snap a photo of a dish** — a self-hosted vision-language model identifies components and estimates grams; nutrition is calculated from the food database and you confirm or correct the result.
- **Search manually**, reuse favorites, copy yesterday's meals, build your own recipes.

The app works fully offline; data syncs with your own server when it is reachable. No third-party LLM APIs, no Google services required.

## MVP features

| Area | Features |
|---|---|
| Goals | Onboarding questionnaire, Mifflin-St Jeor BMR, goal rate (kg/week), protein target, **weekly adaptive TDEE** based on weight trend and intake |
| Diary | 4 configurable meals, grams and household units, copy meal/day, favorites, recipes, water |
| Food input | Barcode & «Честный знак» scanner (offline GS1 parsing), Open Food Facts + shared catalog, nutrition label OCR, photo → components → kcal |
| Progress | Weight log, trend line, intake vs. target charts |
| Nutrients | Calories, protein, fat, carbs always; fiber, sugar, salt in details (or always, via setting) |
| Accounts | Invite-only registration, email + password, data export, full account deletion |
| Admin | In-app section: invites, catalog moderation, ML worker status |

See [docs/product-spec.md](docs/product-spec.md) for user stories and acceptance criteria.

## Architecture

```mermaid
flowchart LR
    subgraph Phone["Android (Kotlin Multiplatform)"]
        UI[Compose UI] --> Domain[Shared domain]
        Domain --> DB[(SQLDelight)]
        Domain --> Outbox[Sync outbox]
        Scanner[CameraX + zxing-cpp] --> Domain
    end

    subgraph Server["Home server (Docker Compose)"]
        API[FastAPI] --> PG[(PostgreSQL<br/>data + job queue)]
        API --> Store[(Photo storage)]
        Worker[ML worker] --> PG
        Worker --> VLM[Self-hosted VLM<br/>OpenAI-compatible]
    end

    Outbox -- HTTPS --> CF[Cloudflare Tunnel] --> API
    API -. lookup .-> OFF[Open Food Facts]
```

Details: [docs/architecture.md](docs/architecture.md) · Decisions: [docs/adr/](docs/adr/)

Diagrams (in Russian, rendered by GitHub): [docs/diagrams/](docs/diagrams/README.md) — context, containers, data model, auth, sync, photo pipeline, domain, user flows, process, roadmap.

## Tech stack

- **Client:** Kotlin Multiplatform (shared domain, data and ViewModels), Jetpack Compose (Material 3), SQLDelight, Ktor Client, Koin, CameraX, zxing-cpp barcode decoding (offline, no Google services), WorkManager. Android first; iOS is on the roadmap.
- **Backend:** Python, FastAPI, SQLAlchemy 2, Alembic, PostgreSQL (also used as the job queue).
- **ML:** Python worker, open-weight vision-language model served through an OpenAI-compatible endpoint (vLLM / llama.cpp / Ollama). Model selected via a reproducible benchmark ([docs/ml/benchmark-plan.md](docs/ml/benchmark-plan.md)).
- **Infra:** Docker Compose, Cloudflare Tunnel, GitHub Actions (CI + signed APK releases).

## Repository layout (planned)

```
apps/android/        Kotlin Multiplatform project
  shared/            domain, data, sync, SQLDelight schema
  androidApp/        Android app (Compose UI, camera, WorkManager)
backend/             FastAPI service, Alembic migrations
ml-worker/           photo recognition worker + benchmark tooling
infra/               docker compose, cloudflared, backup scripts
docs/                product spec, architecture, ADRs, roadmap
```

## Roadmap

1. Spec & architecture ✅ → dev tooling → monorepo skeleton + CI → design system
2. Vertical slices: auth → goals → diary → sync → scanner → weight & adaptive TDEE → photo recognition → admin → export/backups → release
3. v1.1 Health Connect · v2 self-hosted AI assistant (workout plans, meals from your grocery basket) · v3 iOS

Full plan: [docs/roadmap.md](docs/roadmap.md)

## License

Copyright © 2026. All rights reserved. The source is published for portfolio purposes only; no license is granted to use, copy, modify or distribute it.
