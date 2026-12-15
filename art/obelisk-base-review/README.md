# Базовый Обелиск Скверны

Кадры «до» сняты с моделью из коммита `248a9e4`. В каждой паре камера, лесная сцена, время суток и сила обелиска совпадают. Все кадры сняты в Minecraft 26.3 без сторонних шейдеров.

| Сцена | До | После |
| --- | --- | --- |
| День | [PNG](01-day-before.png) | [PNG](02-day-after.png) |
| Ночь | [PNG](03-night-before.png) | [PNG](04-night-after.png) |

- [Статичный обелиск без эмиссии и частиц](05-static.png)
- [Масштаб и плотность текстуры рядом с ванильными блоками](06-vanilla-scale.png)
- [Пять фаз в одном кадре](07-lifecycle.png)
- [Расцвет крупным планом](08-bloom.png)
- [Корона под низким потолком](09-low-ceiling.png)

На кадре с фазами слева направо идут покой, пробуждение, активность, расцвет и угасание. Покой соответствует `OPEN` и завершённому `MEMORIAL`, пробуждение соответствует `FRESH`. Для укоренившегося обелиска визуальный расцвет начинается с силы 67, активность занимает диапазон 34–66, угасание занимает диапазон 1–33. Это клиентское отображение существующих состояний.

## UV и текстуры

- [Развёртка корпуса 64×32](../../veldar-graves/src/main/resources/assets/veldar_graves/textures/block/obelisk/base/shaft.png). Четыре панели 16×32 слева направо соответствуют северу, востоку, югу и западу. По высоте одна панель развёрнута сразу на обе секции. Углублённый шов использует тот же рисунок прожилки.
- [Камень основания и короны](../../veldar-graves/src/main/resources/assets/veldar_graves/textures/block/obelisk/base/masonry.png) и [текстура кристалла](../../veldar-graves/src/main/resources/assets/veldar_graves/textures/block/obelisk/base/core.png).
- [Карта свечения корпуса 64×128](../../veldar-graves/src/main/resources/assets/veldar_graves/textures/block/obelisk/base/glow.png). Полосы сверху вниз содержат разлом, движущееся ядро разлома, руну и отсвет на камне.
- [Отдельная карта свечения кристалла](../../veldar-graves/src/main/resources/assets/veldar_graves/textures/block/obelisk/base/core_light.png) и [прожилки на почерневшей земле](../../veldar-graves/src/main/resources/assets/veldar_graves/textures/block/obelisk/base/ground.png).
- [Нижняя модель с UV граней](../../veldar-graves/src/main/resources/assets/veldar_graves/models/block/obelisk/base_lower.json) и [верхняя модель с UV граней](../../veldar-graves/src/main/resources/assets/veldar_graves/models/block/obelisk/base_upper.json).

`python3 -B tools/gen_obelisk_base.py` собирает ассет из исходных пиксельных рисунков. `./gradlew runClientGameTest` воспроизводит стенд и сохраняет кадры в `build/run/clientGameTest/screenshots/`.
