# Veldar

[![Сборка и тесты](https://github.com/harryp0tt9r/Veldar/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/harryp0tt9r/Veldar/actions/workflows/build.yml)

Мод Fabric для Minecraft 26.3 с артефактами, способностями, ритуалами и системой ресурсов. Мод нужен и на сервере, и у каждого игрока.

В версии 0.5.8 Складень у активных обелисков и в магических руинах отвечает на всплеск эфира летящим сгустком. Когда гул нарастает и ядро разгорается, уходите в сторону или за стену. Вплотную Складень бьёт руками. Правила встреч и команды для проверки собраны в [бестиарии Чутких](docs/SENSITIVE.md). На сервере и у всех игроков используйте одну сборку с протоколом `0.5.8+protocol.16`.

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

Готовые сборки публикуются на странице [Releases](https://github.com/harryp0tt9r/Veldar/releases).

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
