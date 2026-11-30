# Наполнение каталога: «Базовые продукты» и российские товары OFF

Решение — [ADR-0014](../adr/0014-catalog-seed-data-sources.md). Команды идемпотентны: повторный запуск ничего не дублирует и не затирает решения модераторов (скрытые, отклонённые и исправленные вручную строки не трогаются).

## Подготовка

1. Миграция 0010 применена (`alembic upgrade head`; при старте контейнера делается сама). Она пересоздаёт столбцы поиска — на большой `foods` при остановленном API; свежий бэкап ([backup-restore.md](backup-restore.md)).
2. Файлы скачиваются **на сервер или в смонтированный каталог**, не в репозиторий; это недоверенные данные, ничего из них не запускается.

```sh
mkdir -p /srv/vyta/seed  # любой каталог вне репозитория && cd /srv/vyta/seed
# USDA SR Legacy (CC0), ~6 МБ
curl -LO https://fdc.nal.usda.gov/fdc-datasets/FoodData_Central_sr_legacy_food_csv_2018-04.zip
# Open Food Facts, CSV (~1,5 ГБ; ODbL)
curl -LO https://static.openfoodfacts.org/data/en.openfoodfacts.org.products.csv.gz
```

Сверить размер скачанного с `Content-Length` (`curl -sI <url>`): оборванная загрузка даст ошибку формата, но не молча неполные данные. Файл `food_nutrient.csv` должен быть в архиве (набор Foundation Foods от 2026-10-29 в нём отсутствует, берите SR Legacy).

## Базовые продукты (USDA, 1 395 в маппинге)

```sh
docker compose run --rm -v /srv/vyta/seed:/seed:ro backend \
  python -m app.cli import-generic --source usda \
  --file /seed/FoodData_Central_sr_legacy_food_csv_2018-04.zip
```

Ожидаемый результат на чистой базе: 1 395 вставлено, 0 пропущено (энергию проверяют и по общим, и по собственным множителям Atwater продукта). Маппинг (`backend/data/catalog_seed/generic_ru.csv`) входит в образ; другой файл — `--mapping`. Вывод: сколько вставлено/обновлено/без изменений/защищено модератором и список пропущенных строк с причиной (`energy_mismatch`, `implausible_*`, `not in dataset`). Несколько наборов — повторить `--file`.

Правка названий, синонимов, мер — только в CSV (PR, ревью), затем перезапуск команды: строки обновятся на месте (id и id мер сохраняются).

## Российские товары OFF

Сначала пересчёт без записи:

```sh
docker compose run --rm -v /srv/vyta/seed:/seed:ro backend \
  python -m app.cli import-off --file /seed/en.openfoodfacts.org.products.csv.gz --dry-run
```

Затем сам импорт (без `--dry-run`). Читается потоком (порциями по 500, память не растёт), на 5 млн строк — около 10 минут на счёт плюс запись; прогресс — в логе (`seed_off_progress`). В базу попадают только товары со страной `en:russia`, верным штрихкодом, полными правдоподобными ккал/Б/Ж/У на 100 г и согласованной энергией; остальное считается и отбрасывается. Форматы: `.csv`, `.csv.gz`, `.jsonl`, `.jsonl.gz`.

Результат ноябрьской выгрузки 2026-11-30: просмотрено 4 940 837, продано в России 37 697, **подходит 9 123** (не подошли: неполные или неправдоподобные около 20 тыс., штрихкод не GTIN около 5 тыс., внутримагазинный код около 3,4 тыс.; точные числа печатает `--dry-run`). Повторный запуск ничего не меняет (проверено на полной выгрузке: 0 вставлено, 0 обновлено); существующая строка не старее выгрузки не перезаписывается.

## Русские продукты: медианы OFF

```sh
docker compose run --rm -v /srv/vyta/seed:/seed:ro backend   python -m app.cli import-staples --file /seed/en.openfoodfacts.org.products.csv.gz --dry-run
```

Печатает для каждой позиции число найденных продуктов и медианы (ккал/Б/Ж/У) и список пропущенных (меньше 8 продуктов). Без `--dry-run` — записывает (`reference`, `external_id = offmedian:<slug>`, `quality_flags = ["median_of_<n>_off_products"]`). Метод — [ADR-0014](../adr/0014-catalog-seed-data-sources.md) D7; шаблоны названий — `backend/app/services/catalog_seed/staples.py` (правка — через PR). Позиции, которых прогон больше не даёт, показываются в отчёте; `--prune` скрывает их. Ожидаемо на выгрузке 2026-11-30: 17 медиан, 11 пропущено.

## Сироты

`import-generic` и `import-staples` показывают строки в базе, которых нет во входных данных (удалённый или переименованный `source_id`). `--prune` переводит их в `hidden` (исправленные вручную не трогает).

## Проверка

```sh
docker compose exec postgres psql -U vyta -d vyta -c \
  "SELECT source, status, count(*) FROM foods GROUP BY 1, 2 ORDER BY 1, 2"
```

В приложении: поиск «гречка», «куриная грудка», «творог» — «Базовые продукты» идут выше магазинных.

## Откат

Строки `reference` и импортированные `off` можно скрыть в админке (решение модератора сильнее импорта). Полное удаление — `DELETE FROM foods WHERE source = 'reference'` (меры уйдут каскадом; записи дневника хранят снимок КБЖУ, а их `food_id` без внешнего ключа останется «висеть»: клиент видит такой продукт как недоступный и не удаляет запись). Миграция 0010 откатывается только после этого.

## Лицензии и строка «О приложении»

- USDA FoodData Central, SR Legacy: «Данные о питательной ценности: USDA FoodData Central (общественное достояние, CC0 1.0)».
- Open Food Facts: «Данные: Open Food Facts (ODbL 1.0), © участники Open Food Facts, <https://world.openfoodfacts.org>»; изображения OFF не используются.
