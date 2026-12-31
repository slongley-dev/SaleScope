# Скидки «Пятёрочки» через API: магазин → акции → категории

Гайд по получению ценников конкретного офлайн-магазина «Пятёрочки» из собственного приложения.
Сценарий: **выбор магазина → все скидки магазина (сортировка по размеру скидки) → выбор категории → скидки в категории**.

Источник данных — API-шлюз `https://5d.5ka.ru/api/`, тот же, что использует мобильное приложение «Пятёрочки» (v4.6.0).
Доступ **анонимный**: регистрация, токен X5 ID и подпись запроса не нужны.

---

## 1. Требования к запросам (антибот-шлюз)

Перед запросами шлюз проверяет клиента. Без выполнения всех пунктов — `403` со страницей
«Проблемы со связью. Проверьте настройки интернета и VPN».

### 1.1. Cookies ServicePipe

Нужны ровно три cookie домена `.5ka.ru`: **`spid`, `spsc`, `spjser`**.

> ⚠️ Cookie **`spjs` — вредная**: если она присутствует, шлюз отвечает 403 даже при валидных остальных.
> При копировании cookie из браузера — удалите `spjs`.

Как получить cookie:

- **Через браузер**: откройте `https://5d.5ka.ru/health` — при необходимости страница сама решит
  антибот-задачу и перезагрузится. Скопируйте `spid`, `spsc`, `spjser` из DevTools → Application → Cookies.
- **Скриптом** (без браузера): в каталоге проекта лежит эмулятор задачи —
  `node sp_challenge.js` (зависимость: `sp_checkjs.js`). Он пишет готовый jar в `sp_cookies.txt`.
  Cookie живут до 2038 года, но `spsc` может ротироваться (см. п. 1.4).
  Cookie, скорее всего, привязаны к IP — генерируйте их с той же машины, откуда пойдут запросы.

### 1.2. Полный User-Agent браузера

Отправляйте полный UA, например:

```
Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36
```

Сокращённый UA (без `AppleWebKit/KHTML/Safari`) даёт 403 даже с валидными cookies.

### 1.3. Заголовок Referer — для путей `/api/catalog/*`

Запросы к каталогу по «обычному» пути требуют заголовок `Referer` (подойдёт любое значение,
например `https://5ka.ru/`). Для `/api/shops/*` Referer не нужен.

Альтернатива без Referer — кодировать слэши пути как `%2F`:
`/api/catalog%2Fv3%2Flisting` вместо `/api/catalog/v3/listing`. Шлюз такое правило не ловит,
а бэкенд понимает путь корректно. В примерах ниже используется этот вариант.

### 1.4. Ответ `307` — это не ошибка

Иногда шлюз отвечает `307` с `Location` = тот же URL и `Set-Cookie: spsc=...`. Это ротация cookie `spsc`:
нужно обновить `spsc` из ответа и повторить запрос — второй ответ будет уже боевым.

### 1.5. Если прилетел 403

Cookies протухли или собраны неверно → перегенерируйте (`node sp_challenge.js`) и убедитесь, что:
тройника cookie без `spjs`, полный UA, Referer/`%2F` для каталога.

---

## 2. Шаг 1. Выбор магазина

Магазин выбирается по **координатам** (широта/долгота). Координаты конкретного адреса возьмите из любого
геокодера (Яндекс.Геокодер, OSM Nominatim и т.п.).

### 2.1. Ближайший магазин

```
GET https://5d.5ka.ru/api/shops/v1/shops/find-closest?lat=54.7388&lon=55.9721
```

Ответ:

```json
{"sap_code": "36TL", "has_24h_delivery": false}
```

`sap_code` — идентификатор магазина, который дальше используется как `store_id` (например, `36TL` —
Уфа, Пархоменко 123; `Q107` — Санкт-Петербург, Караванная 1).

Возможная ошибка `400` с кодом `15513` («Мы пока не доставляем по выбранному адресу») — точка вне зоны
обслуживания; сдвиньте координаты к жилой застройке.

### 2.2. Карточка магазина (адрес, часы работы)

```
GET https://5d.5ka.ru/api/shops/v1/shops/36TL
```

Ответ содержит: `address`, `city`, `lat`, `lon`, `work_start_time`, `work_end_time`, `delivery_cost`,
`minimal_items_price`, `metro` и др.

---

## 3. Шаг 2. Все скидки магазина

Один запрос отдаёт все акционные товары магазина с ценами — это и есть «ценники» офлайн-магазина
(`mode=store` — цены в зале, не цены доставки):

```
GET https://5d.5ka.ru/api/catalog%2Fv3%2Flisting?store_id=36TL&mode=store&type=discounts&order_by=discount_desc
```

Параметры:

| Параметр | Значение | Назначение |
|---|---|---|
| `store_id` | `sap_code` | магазин |
| `mode` | `store` | цены магазина (офлайн-ценники) |
| `type` | `discounts` | все акции и скидки |
| `order_by` | `discount_desc` | сортировка по **проценту** скидки (см. ниже) |
| `price_min` / `price_max` | число | фильтр по **цене со скидкой** |

Доступные сортировки: `discount_desc` (по размеру скидки), `price_asc`, `price_desc`, `rating_desc`, `popularity`.

### Фильтрация всех скидок магазина

Фильтры работают на **всей** выдаче `type=discounts`, не только внутри категории:

| Параметр | Пример | Проверено |
|---|---|---|
| `price_min` / `price_max` | `price_min=300&price_max=1000` | ✅ фильтрует по цене со скидкой (169 из 1000) |
| `order_by` | `discount_desc` | ✅ |
| `special_offers=true` | | ✅ принимается (выдача не меняется — все товары и так акционные) |
| `excludes` | `excludes=out_of_stock` | ✅ принимается |
| `brands` | `brands=rot-front` | ⚠️ фильтр применяется (выдача пуста) — но набор брендов в ответе не выдаётся |
| `categories` | `categories=251C17046` | ⚠️ с `type=discounts` даёт 0 товаров (ожидался бы список скидки категории); для категории используйте `type=category&category_id=…` |

Итого надёжно фильтруются: **цена** (`price_min`/`price_max`) и **сортировка**. Фильтр «только
товары, которых нет в зале» и выборочный фильтр по категориям внутри `type=discounts` — не работают.

Ответ (фрагмент):

```json
{
  "name": "Акции и скидки",
  "products": [
    {
      "plu": 4452314,
      "name": "Набор для черчения Животные Сафари",
      "prices": {"regular": "229.99", "discount": "69.99", "cpd_promo_price": null},
      "labels": [{"label": "-70%"}],
      "image_links": {"small": ["..."], "normal": ["..."]},
      "rating": {"rating_average": 4.94, "rates_count": 3437},
      "stock_limit": "0"
    }
  ]
}
```

Как читать цены и типы скидок:

- `prices.regular` — обычная цена, `prices.discount` — цена со скидкой (null — прямой скидки нет);
- `prices.cpd_promo_price` — промо-цена «от количества» (в ответе такие товары идут с меткой
  `labels: [{"label": "% от 2 шт"}]` и `promo.rebate.units_to_activate`);
- `labels[]` — текст ценника/бейдж («-70%», «Сейчас сезон» и т.п.);
- `stock_limit` — остаток («0» — товара может не быть в зале).

Ограничения ответа:

- максимум **1000 товаров**, параметров пагинации нет (`limit`/`page_size` игнорируются);
- сортировка `discount_desc` — по проценту скидки; серверный порядок может слегка отклоняться,
  для точной сортировки отсортируйте выдачу на своей стороне.

---

## 4. Шаг 3. Дерево категорий магазина

```
GET https://5d.5ka.ru/api/catalog%2Fv3%2Fstores%2F36TL%2Fcategories?mode=store
```

Ответ — список групп категорий (в Уфе на момент проверки — 20 групп, 116 категорий):

```json
[
  {
    "id": "251C17045",
    "name": "«Пятёрочка» выручает!",
    "type": "category_list",
    "categories": [
      {"id": "251C17046", "name": "Скидки недели", "image_link": "..."},
      {"id": "...", "name": "Выгодно", "...": "..."}
    ]
  }
]
```

`id` категории имеет формат `251C#####`. Группы и категории одинаковы для всех магазинов.

---

## 5. Шаг 4. Скидки внутри категории

Тот же листинг, но `type=category` и `category_id` из шага 3:

```
GET https://5d.5ka.ru/api/catalog%2Fv3%2Flisting?store_id=36TL&mode=store&type=category&category_id=251C17046&order_by=discount_desc
```

Ответ — тот же формат, что в шаге 2 («Скидки недели» в Уфе — 625 товаров).

Для выбора конкретной категории используйте именно `type=category&category_id=…`:
вариант `type=discounts&categories=<id>` в живой проверке вернул 0 товаров.

---

## 5а. Полная карточка товара (фото, состав, характеристики)

В листингах — только цены и миниатюра. За полной информацией (описание, состав, allergens,
КБЖУ, фото в полном разрешении) — эндпоинт карточки товара:

```
GET https://5d.5ka.ru/api/catalog%2Fv2%2Fstores%2F36TL%2Fproducts%2F4452314?mode=store
```

(`plu` — идентификатор товара из листинга.)

Проверенные поля ответа:

- `image_links` (`small`, `normal`) и `main_v2_photo` — фото товара;
- `description` / `description_html` — описание (у непищевых товаров может быть null);
- `ingredients` / `ingredients_html` — состав;
- `allergens` — аллергены;
- `nutrients` — пищевая ценность (КБЖУ);
- `attributes` — характеристики;
- `prices`, `promo`, `labels` — те же цены и метки, что в листинге, но полнее;
- `available_status`, `stock_limit` — наличие в магазине.

Эндпоинт тоже идёт через WAF — те же правила cookies/UA/Referer (или `%2F`-путь, как выше).

---

## 6. Полный пример (Python, requests)

Готовый проверенный скрипт: `guide_demo.py` в каталоге проекта (подставьте свои cookies)
и библиотека-клиент `pya_client.py` с обработкой ротации `spsc`:

```python
import requests

BASE = 'https://5d.5ka.ru/api/'
UA = ('Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 '
      '(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36')

s = requests.Session()
s.headers.update({'User-Agent': UA, 'Referer': 'https://5ka.ru/'})
s.cookies.update({'spid': '<spid>', 'spsc': '<spsc>', 'spjser': '<spjser>'})  # без spjs!


def get(path, params=None):
    r = s.get(BASE + path, params=params, allow_redirects=False)
    if r.status_code == 307:          # ротация spsc — повторить
        r = s.get(BASE + path, params=params)
    r.raise_for_status()
    return r.json()


# 1. Магазин по координатам
sap = get('shops/v1/shops/find-closest', {'lat': 54.7388, 'lon': 55.9721})['sap_code']
card = get(f'shops/v1/shops/{sap}')
print(sap, card['address'])

# 2. Все скидки магазина по размеру скидки
discounts = get('catalog%2Fv3%2Flisting', {
    'store_id': sap, 'mode': 'store', 'type': 'discounts',
    'order_by': 'discount_desc'})['products']
for p in discounts[:10]:
    pr = p['prices']
    print(p['name'], pr['regular'], '->', pr['discount'], p['labels'][0]['label'])

# 3. Категории
tree = get(f'catalog%2Fv3%2Fstores%2F{sap}%2Fcategories', {'mode': 'store'})
cats = [c for group in tree for c in group.get('categories', [])]

# 4. Скидки первой категории
in_cat = get('catalog%2Fv3%2Flisting', {
    'store_id': sap, 'mode': 'store', 'type': 'category',
    'category_id': cats[0]['id'], 'order_by': 'discount_desc'})['products']
```

Курс `curl` (разовая проверка) — подставьте значения cookie из `sp_cookies.txt`:

```bash
curl 'https://5d.5ka.ru/api/catalog%2Fv3%2Flisting?store_id=36TL&mode=store&type=discounts&order_by=discount_desc' \
  -A 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36' \
  -H 'Referer: https://5ka.ru/' \
  -H 'Cookie: spid=...; spsc=...; spjser=...'
```

---

## 7. Частые проблемы

| Симптом | Причина и решение |
|---|---|
| `403` «Проблемы со связью…» | Нет/протухли cookies, сокращённый UA, или нет Referer на `/api/catalog/*` (см. §1) |
| `403` при «валидных» cookie | Не удалён cookie `spjs` — отправляйте только `spid`, `spsc`, `spjser` |
| `307` | Ротация `spsc`: обновить cookie из `Set-Cookie` и повторить запрос (§1.4) |
| `400 {"code":15513}` на find-closest | Координаты вне зоны обслуживания — сдвинуть точку (§2.1) |
| `404 «Категория не найдена» | Неверный `category_id` (формат `251C#####`, из дерева §4) |
| `422 Field required` | Не переданы обязательные `mode` и/или `type` (§3, §5) |

---

## 8. Файлы проекта

| Файл | Назначение |
|---|---|
| `discounts-guide.md` | этот гайд |
| `pya_client.py` | готовый клиент: cookies + ротация `spsc` + методы всех шагов (`find_closest`, `shop_card`, `store_discounts`, `category_tree`, `category_discounts`) |
| `guide_demo.py` | минимальный сценарий на `requests` |
| `sp_challenge.js` + `sp_checkjs.js` | генератор cookie ServicePipe без браузера: `node sp_challenge.js` |
| `sp_cookies.txt` | текущий jar cookies (обновляется клиентами автоматически) |
| `RESEARCH.md` §8 | детали шлюза и протокола для отладки |
| `pyaterochka-api.md` | справочник по остальным эндпоинтам (поиск, фильтры, карточка товара) |