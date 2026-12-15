# PLAN: интеграция готовых задач 0.3.x

База: актуальный `origin/feature/0.3.5-cold-second-wind` = `6ec839392d26ee3d66153306ce7c886faebde1a8` (`0.3.5: обновить документы и версию`). Интеграционная ветка: `feature/0.3.x-integration`. Worktree: `/Users/aleksandr/claude code rus/Veldar-agent-worktrees/0.3.x-integration`.

Основное дерево с незакоммиченными изменениями, удалением валки и пользовательскими документами не является источником интеграции. Эти изменения не редактировать, не коммитить и не удалять. Generated-файлы, build outputs, Graphify exports и кэши не включать. Новые механики и отсутствующие этапы не реализовывать. PNG не загружать в модель.

## Инвентарь и единый набор

### 0.3.7 «Калитка» — принято к интеграции

- Цель: существующая сила `veldar:wicket` на Z, stage 2; скрытие цели, Отсвет активировавшего, vanilla звук/частицы, знаки и transient-очистка без содержимого следующих этапов.
- Основная ветка/worktree: `feature/0.3.7-wicket`, `/Users/aleksandr/claude code rus/Veldar-agent-worktrees/0.3.7-wicket`.
- Базовый хэш: `6ec839392d26ee3d66153306ce7c886faebde1a8`.
- Итоговый хэш разработчика: `bbc743c670a549d45e46f3de1c9a1907fe5acf27`; исправление ревью серверной части: `17b3e7d7de58525839a5f1bfa9feecd4e53938de`.
- Компоненты: server `feature/0.3.7-wicket-server` (исправленный HEAD `17b3e7d7de58525839a5f1bfa9feecd4e53938de`), client `feature/0.3.7-wicket-client` (HEAD `ddcf1d72850602bf22e7a8bba76321b516649e94`). Все три worktree чистые.
- Зависимости: только принятая база 0.3.5; зависимостей от других готовых задач цикла нет.
- Изменённые файлы: `PLAN.md`; `DispatchGameTest.java`, `ManaCostGameTest.java`, `PowerTableGameTest.java`, `VeldarClientGameTest.java`, новый `WicketGameTest.java`; `src/gametest/resources/fabric.mod.json`; `Veldar.java`, существующий `LivingEntityMixin.java`, новые `patrol/Wicket.java` и `patrol/WicketRules.java`, `power/Ambience.java`; `en_us.json`, `ru_ru.json`; новые `sign/wicket.png` и `sign/otsvet.png`; `data/veldar/veldar/power/wicket.json`.
- Заявленные и подтверждённые изолированные проверки исходного набора: `runGameTest` — 1040 tests, 0 failures/errors/skipped, включая 14 wicket tests; JAR собран; `runClientGameTest` завершился, `0050_wicket_signs.png` создан; `git diff --check` чистый. После исправления `17b3e7d`: `compileJava compileGametestJava` и полный `runGameTest` зелёные, 1040/1040; server worktree чистый.
- Ревью: отдельное свежее ревью нашло один major в формуле `visibility_range`; разработчик server-компонента исправил его в `17b3e7d` и добавил reload-тест с дальностью 6. Итоговое свежее ревью integration diff обязательно после полных проверок.
- Состояние интеграции: одна волна завершена через cherry-pick; исходные кодовые деревья совпадают, отличия только в сводном PLAN и исправлении `17b3e7d`. Конфликтов не было. Свежее high-reasoning ревью полного integration diff: blocker/major/minor нет. После ревью установлена фактическая версия 0.3.7 и обновлены профильные документы.

### Результаты полных проверок integration

- `git diff --check` — чисто; tracked worktree чистое, generated/build/Graphify-файлы в diff отсутствуют. В добавленном игровом коде TODO/FIXME нет.
- Компиляция main/client/gametest и обработка ресурсов — **BUILD SUCCESSFUL**.
- `./gradlew clean build` — **BUILD SUCCESSFUL**; `runGameTest` — **1040 tests, 0 failures/errors/skipped**, включая 14 wicket tests.
- `./gradlew runClientGameTest` — **BUILD SUCCESSFUL**.
- Создан и проверен `build/libs/veldar-0.3.5.jar`: классы Калитки, mixin config, lang, power JSON, оба sign PNG и nested graves JAR присутствуют, дубликатов ZIP-записей нет. Версия до документарного шага остаётся 0.3.5.
- Оба новых sign PNG имеют размер 16×16, корректные CRC и IEND. Client game-test создал 90 PNG, включая `0050_wicket_signs.png` (854×480, корректные CRC/IEND). PNG в модель не загружались, визуальная читаемость не проверялась.
- Кросс-проверки кода и тестов: одна регистрация `Wicket.init`, одного code effect и scheduler `wicket`; существующие damage/heal hooks в `LivingEntityMixin` сохранены. Тесты подтверждают одну оплату и cooldown, отказ без списаний, независимое окончание Калитки/Отсвета, повторную активацию без дублей, смерть/logout/смену мира/server stop, valid/invalid reload и отсутствие MobEffect. Persistent-поля и сетевая модель не добавлялись. Полный набор старых server/client тестов, включая холод, Ману, Горнило, старые силы и legacy world, зелёный. Физический restart и живая игра с друзьями не проводились.

### Матрица пересечений

| Файл/группа | 0.3.7 server | 0.3.7 client | Иные готовые задачи |
|---|---:|---:|---:|
| `Veldar.java`, `LivingEntityMixin.java`, `Ambience.java`, `wicket.json` | да | нет | нет |
| `Wicket.java`, `WicketRules.java`, `WicketGameTest.java` | да | нет | нет |
| `DispatchGameTest.java`, `ManaCostGameTest.java`, `PowerTableGameTest.java`, gametest `fabric.mod.json` | да | нет | нет |
| `VeldarClientGameTest.java`, lang, два sign PNG | нет | да | нет |
| `PLAN.md` | общий интеграционный документ | общий интеграционный документ | нет |

Между server и client нет пересечений по tracked-файлам. Межзадачных конфликтов нет: набор состоит из одной задачи. Существующие регистрации, mixin и тесты сохраняются; сторона конфликта не выбирается целиком по новизне.

## Порядок интеграции

1. Перенести плановый `bbc743c`, затем зафиксировать этот сводный PLAN отдельным коммитом.
2. Одна волна: cherry-pick не merge-коммитов `584c759`, `fe0c898`, `f63cc98`, `e35a887`, `1af1478`, `ddcf1d7`, затем исправления `17b3e7d`. Merge-коммиты исходной ветки не дублировать: их содержимое уже представлено этими коммитами.
3. Проверить diff и patch-эквивалентность исходного дерева с учётом сводного PLAN и исправления. Запустить компиляцию и изолированные проверки затронутой задачи; ошибки вернуть разработчику.
4. После всего набора один раз выполнить полные проверки: `git diff --check`, `./gradlew clean build`, `./gradlew runClientGameTest`, проверку JAR, всех JUnit-отчётов, новых ресурсов и PNG, `git status`, generated-файлов, TODO/FIXME и регистраций.
5. Отдельно проверить одиночные регистрации силы/обработчиков/mixin/hooks, оплату и cooldown, независимую очистку Калитки и Отсвета, смерть/logout/restart/server stop, valid/invalid reload, два клиента, холод 0.3.5, старые Мана/Горнило/силы, чтение старого мира и отсутствие незапланированных persistent-полей и содержимого 0.3.8+/0.4+.
6. Передать новому high-reasoning ревьюеру только итоговый PLAN, полный diff от базы, результаты проверок и списки принятых/исключённых задач. Blocker/major возвращать разработчикам; полные проверки и свежее ревью после каждого круга, максимум три круга.
7. Только после зелёных проверок и чистого ревью обновить версию и профильные документы строго по факту, затем push только `feature/0.3.x-integration` и ожидание зелёного CI итогового HEAD. Не force-push, не merge main, не tag/release.

## Исключения

- Ветки 0.3.1–0.3.5 и их developer/review/fix/worktree ветки: старые этапы, уже содержатся в базе либо относятся к её истории; не интегрировать повторно.
- `main`, чужие integration-ветки, detached review/world-smoke/balance worktree: не являются готовыми задачами текущего набора.
- 0.3.6: отдельного шага нет по ROADMAP, лагеря и якорь уже перенесены в 0.3.4.
- 0.3.8, 0.3.10–0.3.13, 0.3.15, 0.3.17, 0.3.19: готовых веток/worktree и коммитов не найдено; не реализовывать.
- 0.3.9 исключена вместе с отсутствующей обязательной зависимостью 0.3.8; 0.3.14 — с отсутствующей 0.3.12; 0.3.16 и 0.3.18 — с отсутствующим общим каркасом 0.3.17. Самих готовых веток зависимых задач также не найдено.
- Незакоммиченное удаление валки, изменения игровых файлов и пользовательские документы в основном дереве: посторонняя незавершённая работа, не включать.

PNG проверяются только по наличию и автоматическим тестам. Визуальная читаемость не заявляется проверенной; живая игра с друзьями не проводится.
