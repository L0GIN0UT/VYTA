# ADR-0001: Kotlin Multiplatform, сначала Android

- Статус: принято
- Дата: 2026-11-29

## Контекст

Нужен мобильный клиент с надёжной камерой и сканером кодов, работающий офлайн. iOS желателен, но позже: публикация и тестирование под iOS сложнее, а целевые пользователи сейчас на Android.

## Решение

Клиент на Kotlin Multiplatform + Compose Multiplatform. Домен, данные, синхронизация и схема БД (SQLDelight) — в `shared/commonMain`. Платформенные части (CameraX, zxing-cpp — [ADR-0012](0012-barcode-decoder-zxing-cpp.md), WorkManager) — в `androidMain`/`androidApp`. В MVP собирается только Android (minSdk 26).

Уточнение ([ADR-0009](0009-ui-architecture.md)): UI на Compose пишется только в `androidApp` (Jetpack Compose, не Compose Multiplatform); общими остаются домен, данные, синк и слой представления (ViewModel).

## Последствия

- Android получает нативный доступ к камере и фоновым задачам без мостов.
- iOS позже переиспользует домен, данные и синк; заново пишется только платформенный слой.
- Библиотеки выбираются с поддержкой KMP (SQLDelight, Ktor, Koin, kotlinx.serialization).
- Сборка KMP сложнее чистого Android-проекта — компенсируется CI с самого начала.

## Альтернативы

- **Чистый Kotlin + Jetpack Compose** — проще, но iOS пришлось бы писать с нуля.
- **Flutter** — один код, но другой язык и слабее интеграция с нативными API камеры и фоновых задач.
- **React Native / Expo** — офлайн-БД и фоновые задачи требуют больше нативных модулей.
- **PWA** — ограниченный доступ к камере и фону, особенно на iOS.
