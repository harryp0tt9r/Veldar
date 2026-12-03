# Наследие Велдаров (мод Fabric)

Мод для сервера «Наследие Велдаров»: артефакты, книги и обряды. Ставится и на сервер, и игрокам. Заменяет Skript-версию из `Veldar-plugin` и мост клавиш `VeldarKeyBridge`.

План перехода и этапы: [docs/PLAN_MOD.md](docs/PLAN_MOD.md).

## Версии

| Что | Версия |
|---|---|
| Minecraft | 26.3 |
| Fabric Loader | 0.19.5 |
| Fabric API | 0.162.0+26.3 |
| Loom | 1.18 |
| Java | 25 |

## Сервер для друзей

Перед первым вечером: копия мира с остановленного сервера, `spawn-protection=0` в `server.properties`, правила `spawn_phantoms false`, `players_sleeping_percentage 50`, `keep_inventory false`, Последний Очаг на ровном месте у базы с двумя свободными блоками над ним (`/veldar hearth give`). Подробно, с установкой мода и списком проверок: [docs/CHECKLIST.md](docs/CHECKLIST.md).

## Сборка и тесты

```sh
./gradlew build                  # jar в build/libs и серверные gametest
./gradlew runClientGameTest      # клиентские тесты: открывается окно игры, делаются скриншоты
./gradlew runClient              # игра с модом
./gradlew runServer              # сервер с модом
```

- Отчёт серверных тестов: `build/test-results/gametest/junit.xml`.
- Скриншоты клиентских тестов: `build/run/clientGameTest/screenshots/`.

## CI

GitHub Actions (`.github/workflows/build.yml`) на каждый push:
- `build`: сборка и серверные тесты, jar прикладывается к прогону;
- `client_game_test`: клиент под виртуальным экраном, скриншоты прикладываются к прогону.

Тег `v*`, например `v0.1.0`, дополнительно создаёт релиз с jar.

## Устройство

```
src/main/java      общий код (сервер и клиент)
src/client/java    только клиент: клавиши, HUD, экраны
src/gametest       тестовый мод veldar-test: серверные и клиентские тесты
docs/              планы, лор, тексты книг
```
