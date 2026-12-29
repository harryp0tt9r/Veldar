# Veldar

[![Сборка и тесты](https://github.com/harryp0tt9r/Veldar/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/harryp0tt9r/Veldar/actions/workflows/build.yml)

Мод Fabric для Minecraft 26.3 с артефактами, способностями, ритуалами и системой ресурсов. Мод нужен и на сервере, и у каждого игрока.

В 0.7.9 Изборник показывает раскладки, плату и требуемый резерв для подъёмов на большом Горниле. Для подъёма на II ступень нужны два Пепла Скверны с Чутких. Для подъёма на III нужна одна Слеза, которую игрок получает за победу над Складнем.

Установите на сервер и все клиенты одну сборку. Для 0.7.9 идентификатор сетевой совместимости — `0.7.9+protocol.30`.

Архив 0.6.13 включает [описание сборки](docs/LOCAL_0.6.md) и [маршрут для друзей](docs/CHECKLIST.md).


## Совместимость

| Компонент | Версия |
|---|---|
| Minecraft | 26.3 |
| Fabric Loader | 0.19.5 |
| Fabric API | 0.162.0+26.3 |
| Java | 25 |

## Установка

1. Установите Fabric Loader и Fabric API указанных версий.
2. Поместите Jar мода в каталог `mods` на сервере и клиенте.
3. Перед установкой на существующий мир сделайте резервную копию.

JAR из успешной сборки `main` доступен как артефакт [GitHub Actions](https://github.com/harryp0tt9r/Veldar/actions/workflows/build.yml?query=branch%3Amain). Сборки с тегами публикуются на странице [Releases](https://github.com/harryp0tt9r/Veldar/releases).

## Сборка

Требуется JDK 25.

```sh
git clone https://github.com/harryp0tt9r/Veldar.git
cd Veldar
./gradlew build
```

Jar появится в `build/libs/`. Команда также запускает серверные игровые тесты.

Дополнительные команды:

```sh
./gradlew runClientGameTest  # клиентские тесты
./gradlew runClient          # запуск клиента
./gradlew runServer          # запуск сервера
```

## Структура проекта

```text
src/main/java       общий код
src/client/java     клиентский код
src/gametest        игровые тесты
veldar-graves       модуль могил
docs                документация
```

## CI

GitHub Actions запускает сборку, серверные и клиентские тесты для каждого push и pull request. Тег `v*` после успешных проверок создаёт GitHub Release.

## Лицензия

Основной мод распространяется по лицензии [MIT](LICENSE).

Каталог `veldar-graves` содержит производную Universal Graves и распространяется отдельно по [LGPL-3.0](veldar-graves/LICENSE). Сведения об исходном проекте и изменениях находятся в [NOTICE](veldar-graves/NOTICE) и [CHANGES.md](veldar-graves/CHANGES.md).
