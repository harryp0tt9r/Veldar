# Чуткие в Blockbench

| Файл | Модель |
|---|---|
| faceless.bbmodel | Пустолицый, ремесленник |
| trader.bbmodel | Пустолицый, торговец |
| watchman.bbmodel | Дозорный |
| crawler.bbmodel | Ползун |
| folder.bbmodel | Складень |
| lost.bbmodel | Заблудший |

Откройте любой проект в Blockbench. Внутри лежат обе текстуры и иерархия подвижных частей в позе покоя. Для просмотра фокусатора Складня можно скрыть группу `seal` и включить `core`. В игре движениями управляет `SensitiveModel.java`, а свечением — `SensitiveRenderer.java`.

Игровая геометрия хранится в `src/client/java/dev/veldar/sensitive/SensitiveMesh.java`. Правки из редактора нужно перенести туда вручную. Сохраните свои варианты отдельно перед повторным экспортом. Команда `python3 tools/export_sensitive.py` из корня проекта перезаписывает шесть файлов на основе игровой геометрии и текстур. Нужны Python 3 и JDK 25.
