# 08. Домен: дневник и расчёт нормы

## Состояния записи дневника

`diary_entries.status` — `draft`, `recognizing`, `confirmed`; удаление — tombstone (`deleted_at`). В итоги дня (`DayTotals`) попадают только `confirmed` записи со снимком КБЖУ. Все пути записи — ручное добавление (`AddDiaryEntry`), поиск, скан, рецепт, копирование дня и подтверждение фото — сразу создают `confirmed`. Черновик по фото — это **не** запись дневника, а строка локальной таблицы `photo_drafts` ([ADR-0017](../adr/0017-photo-drafts-client.md), состояния — [07-photo-pipeline.md](07-photo-pipeline.md#черновик-на-клиенте-photo_drafts-планируется)). `draft` и `recognizing` остались в схеме только для совместимости: новых таких строк никто не создаёт.

```mermaid
stateDiagram-v2
    state "draft / recognizing<br/>устаревшие, только чтение" as Legacy
    state "confirmed<br/>в итогах дня" as Confirmed
    state "tombstone<br/>deleted_at = updated_at" as Tombstone

    [*] --> Confirmed: ручной ввод, поиск, скан, рецепт, копирование дня
    [*] --> Confirmed: подтверждение черновика фото (N записей, 4.7)
    [*] --> Legacy: только из старых данных, новых нет
    Confirmed --> Confirmed: правка граммов или меры (UpdateDiaryEntry)
    Legacy --> Tombstone: «Удалить»
    Confirmed --> Tombstone: удаление (DeleteDiaryEntry)
    Tombstone --> [*]
```

- Tombstone «липкий»: ни локальная запись, ни `pull`, ни сервер не «оживляют» удалённую запись (delete-wins, ADR-0008).
- Неизвестное значение статуса из БД читается как `draft`: запись видна только для чтения (с действием «Удалить») и не входит в итоги.
- Схема гарантирует: у `confirmed` есть продукт или рецепт и снимок КБЖУ; продукт и рецепт одновременно не заданы; граммы больше 0 и не больше 5000.
- Копирование дня (`CopyDiaryEntries`) копирует только `confirmed` записи и выдаёт им новые id.
- Неудачное распознавание (`failed` / `expired` задачи) записей дневника не касается: черновик в `photo_drafts` предлагает «Повторить» или «Записать вручную».

## Стартовая норма (есть, 4.2a)

`PlanCalculator.initialPlan`, константы — `GoalsConfig`, `MacroSettings`.

```mermaid
flowchart TD
    In["Пол, дата рождения, рост, вес,<br/>активность, темп r кг/нед"] --> Age{"возраст 18–100?"}
    Age -- "младше 18" --> Minor["Unsupported MINOR<br/>расчёт не выполняется"]
    Age -- "да" --> Range{"рост 120–230 см,<br/>вес 30–300 кг?"}
    Range -- "нет" --> Invalid["Invalid с полем"]
    Range -- "да" --> Bmr["BMR по Миффлину — Сан Жеору<br/>10·вес + 6.25·рост − 5·возраст<br/>+5 ♂ или −161 ♀"]
    Bmr --> Tdee["TDEE₀ = BMR × активность<br/>1.2 / 1.375 / 1.55 / 1.725 / 1.9"]
    Tdee --> Delta["Δ = r × 7700 / 7 ккал в день"]
    Delta --> RateW{"темп больше 1% массы в неделю (сушка)<br/>или 0.5% (набор)?"}
    RateW -- "да" --> Warn1["предупреждение RateTooAggressive"]
    RateW -- "нет" --> Raw
    Warn1 --> Raw["raw = TDEE₀ + Δ"]
    Raw --> Floor["floor = max(BMR, 1200 ♀ или 1500 ♂)<br/>округлить вверх до 10"]
    Floor --> Below{"raw меньше floor?"}
    Below -- "нет" --> Round["норма = raw до ближайших 10 (5 вверх)"]
    Below -- "да, разрешено явно" --> Keep["оставить raw до 10,<br/>BelowFloor без подрезки"]
    Below -- "да, не разрешено" --> Clamp["норма = floor<br/>BelowFloor, если raw ниже неокруглённой границы"]
    Round --> Hard{"норма меньше 1000?"}
    Keep --> Hard
    Clamp --> Hard
    Hard -- "да" --> Min["норма = 1000<br/>BelowHardMinimum"]
    Hard -- "нет" --> Macros
    Min --> Macros["Белок 1.8 г/кг (1.2–2.4), жир 0.8 г/кг (от 0.6),<br/>углеводы — остаток от нормы, граммы до целых<br/>остаток меньше 0: углеводы 0, CarbsNegative"]
    Macros --> Plan["Plan: BMR, TDEE, Δ, норма, БЖУ, предупреждения"]
```

## Адаптивный TDEE, еженедельно (домен — 4.2a; данные, запуск, экраны и отмена — 4.6)

`AdaptiveTdee.recompute`, тренд — `WeightTrend` (EMA с учётом пропусков). Запускает `SuggestNorm` ([ADR-0015](../adr/0015-adaptive-tdee.md)): раз в неделю, окно заканчивается вчера; результат — предложение, которое принимает или отклоняет пользователь.

```mermaid
flowchart TD
    Open(["SuggestNorm"]) --> HasPlan{"есть профиль и план?"}
    HasPlan -- "нет" --> NoPlan["NoPlan"]
    HasPlan -- "да" --> Due{"прошло 7 дней с начала плана<br/>или с последнего «Оставить»?"}
    Due -- "нет" --> NotDue["NotDue(dueOn)"]
    Due -- "да" --> Calc["AdaptiveTdee.recompute<br/>окно: 14 дней до вчера, BMR по тренду веса"]
    Calc --> Res{"результат"}
    Res -- "мало данных" --> Insuff["Insufficient(причина)"]
    Res -- "входные данные вне границ" --> Inv["Invalid"]
    Res -- "норма не изменилась, нет расчёта ниже границы" --> Same["Unchanged(currentKcal, checkedOn)<br/>в дневнике не показывается;<br/>в прогрессе «Норма подходит»"]
    Res -- "иная норма, либо норма на границе и расчёт ниже" --> Prop["Proposal(NormSuggestion)<br/>удержание на границе: «Оставить», без «Принять»"]
    Prop --> Choice{"решение пользователя"}
    Choice -- "принять" --> Save["AcceptNormSuggestion:<br/>новый goal_plan с сегодняшней даты<br/>через ProfileRepository.saveIfCurrent<br/>(проверка и запись — одна транзакция)"]
    Choice -- "поставить ниже границы<br/>(только после подтверждения)" --> SaveLow["AcceptNormSuggestion(allowBelowFloor = true):<br/>норма из belowFloor, belowFloorConfirmed = true"]
    Choice -- "оставить" --> Dismiss["DismissNormSuggestion:<br/>возвращает дату следующей проверки (+7 дней)"]
    Save --> Undo["UndoAcceptNorm (в снэкбаре «Отменить»):<br/>прежний план и вес профиля с сегодняшней даты,<br/>предложение снова доступно; проверка по токену<br/>(план и profileUpdatedAt из той же транзакции)"]
    SaveLow --> Undo
```

```mermaid
flowchart TD
    Start(["окно N = 14 дней"]) --> Win{"данных хотя бы за 10 дней?"}
    Win -- "нет" --> Ins["Insufficient: норма не меняется,<br/>пользователь видит причину"]
    Win -- "да" --> Wi{"взвешиваний 4 и больше?"}
    Wi -- "нет" --> Ins
    Wi -- "да" --> Cd{"полных дней 10 и больше?<br/>(отмечен или от 1200 ккал)"}
    Cd -- "нет" --> Ins
    Cd -- "да" --> Trend["Тренд: trend += α_eff·(w − trend)<br/>α_eff = 1 − (1 − 0.1)^gap"]
    Trend --> Obs["TDEE_obs = avg_intake −<br/>(trend_end − trend_start) × 7700 / days"]
    Obs --> Smooth["TDEE_new = 0.7·TDEE_prev + 0.3·TDEE_obs"]
    Smooth --> Step["Ограничить ±150 ккал от TDEE_prev"]
    Step --> Safety["Ограничить [1.1·BMR, 2.5·BMR]<br/>BMR по текущему тренду веса"]
    Safety --> Over{"граница BMR сдвинула<br/>больше чем на 150?"}
    Over -- "да" --> Flag["bmrBoundOverrodeWeeklyLimit"]
    Over -- "нет" --> Target
    Flag --> Target["норма = TDEE_new + Δ<br/>та же политика floor, 10 ккал и 1000"]
    Target --> Conf{"предупреждения, флаг BMR<br/>или норма сдвинулась больше 150?"}
    Conf -- "да" --> Ask["requiresConfirmation:<br/>автопринятие выключено"]
    Conf -- "нет" --> Auto["Предложение можно принять автоматически"]
```

Все коэффициенты (`α`, `N`, сглаживание, ограничения) — конфигурация домена (`GoalsConfig`) и покрыты unit-тестами на эталонных примерах.
