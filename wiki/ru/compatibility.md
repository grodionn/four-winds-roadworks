# Совместимость

## Версии Minecraft и загрузчики

В [таблице сборок](https://github.com/grodionn/four-winds-roadworks/blob/main/ports/README.md) найдите свою версию игры и загрузчик. В той же строке указаны зависимости.

Four Winds 0.7.2 — последняя версия для Minecraft 1.12.2 на Forge и Legacy Fabric. В обеих сборках нет редактора дорог.

## Куда ведут дороги в сборке?

Примеры из миров на NeoForge 1.21.1 и Forge 1.20.1. Постройка должна появиться в мире и находиться в пределах досягаемости дорожной сети.

| Мод | Куда идти |
| --- | --- |
| Dungeons and Taverns | Деревни, таверны и руины |
| Repurposed Structures | Деревни, аванпосты, храмы, пирамиды, хижины, иглу, особняки и руины |
| Towns and Towers, ChoiceTheorem’s Overhauled Village | Деревни и аванпосты CTOV |
| YUNG’s Better Desert Temples, Better Jungle Temples и Better Witch Huts | Храмы и хижины, которыми моды заменяют обычные постройки |
| Explorify, When Dungeons Arise | Таверны и руины Explorify, паб Greenwood |
| Nature’s Spirit, Ice and Fire | Деревни Nature’s Spirit и деревни пикси Ice and Fire |
| Structory на Forge 1.20.1 | Руины с остатками старых дорог |

В тестовой сборке с дорогами работали Moog’s Voyager Structures, Geophilic, YUNG’s Bridges и Waystones. К постройкам из этих модов отдельные дороги могут не вести.

## Как добавить пункты назначения?

На Minecraft 1.16.5 и новее перед созданием мира откройте **Дороги...**. На вкладке **Места** выберите постройки, к которым могут вести дороги.

В версиях с тегами структур добавляйте поселения в `fourwindsroadworks:destinations`, достопримечательности в `fourwindsroadworks:landmarks`, а руины в `fourwindsroadworks:ruins`. Название на указателе задают теги `fourwindsroadworks:sign/`.

## Рельеф и другие моды

- В биомах Terralith, Oh The Biomes We’ve Gone, Biomes O’ Plenty и Regions Unexplored покрытие зависит от биома. Для других биомов задайте стиль тегами `fourwindsroadworks:road_style/`.
- Дорога расчищает деревья из Dynamic Trees. В обычном мире она может пройти через город The Lost Cities. В отдельном измерении этого мода дороги Four Winds не появляются.
- Сборку на NeoForge 1.21.1 проверяли с C2ME, Lithium, Noisium, ModernFix и FerriteCore. На клиенте также использовали Sodium, Iris и Distant Horizons.

## Via Romana

С Four Winds 0.6.1 для быстрого перемещения подходят и дороги, проложенные трамбовкой. На Forge 1.19.2 Via Romana 1.1.3 распознаёт в основном мощёные магистрали.

## TerraFirmaCraft

Для трамбовок в TFC нужны пиломатериалы, булыжник, кованое железо или сталь. Покрытие делают из местной почвы, камня и кирпичей. В TFC нет обычных деревень Minecraft. Ищите дороги между перекрёстками и постройками из других модов.

## Как включить Roads and Roofs TFC?

Установите [Roads and Roofs TFC](https://modrinth.com/mod/ca9X1Phr) и включите `styles` и `roadsAndRoofs`. Ищите его блоки в центре ровных участков дороги. Не удаляйте аддон, если эти блоки уже есть в мире.

На NeoForge 1.21.1 для Roads and Roofs 1.0.4 нужны [Block Runner](https://modrinth.com/mod/block-runner) и [Puzzles Lib](https://modrinth.com/mod/puzzles-lib). Если в журнале есть ошибки рецептов черепицы, проверьте ArborFirmaCraft. В нашей сборке они исчезли с версией 2.1.4.

## Tectonic и Terralith

На NeoForge 1.21.1 дороги генерируются с Tectonic 3.0.28, Terralith 2.6.2 и Lithostitched 1.8.1. Стыки склонов и кроны у обочин ещё не проверены.

## Ошибка генерации

К [сообщению на GitHub](https://github.com/grodionn/four-winds-roadworks/issues/new/choose) приложите скриншот, координаты, сид, пресет мира и список модов. Укажите версию Minecraft и загрузчик.
