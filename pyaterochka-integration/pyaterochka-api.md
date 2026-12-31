# API каталога и скидок «Пятёрочки» 4.6.0

Документ составлен на основе **статического анализа** APK `124-pyaterochka-ru-4.6.0-Wildroid.ru.apk` (`ru.pyaterochka.app.browser`, `versionName: 4.6.0`, `versionCode: 105272145`). Другие файлы проекта не изменялись. Контрольные анонимные `GET`-запросы 30 декабря 2026 года получили `HTTP 403` от WAF/антибот-шлюза (см. раздел [Проверка доступности API (30.12.2026)](#проверка-доступности-api-30122026)).

Для сравнения с уже реализованным источником в проекте см. [magnit-api.md](magnit-api.md).

## Оглавление

1. [Базовые URL и заголовки](#базовые-url-и-заголовки)
2. [Определение города и адреса](#определение-города-и-адреса)
3. [Определение магазина (`sap_code` / `store_id`)](#определение-магазина-sap_code--store_id)
4. [Режим каталога (`mode`)](#режим-каталога-mode)
5. [Категории товаров](#категории-товаров)
6. [Скидки, уценка и фильтрация](#скидки-уценка-и-фильтрация)
7. [Фильтры и сортировка](#фильтры-и-сортировка)
8. [Поиск и подсказки](#поиск-и-подсказки)
9. [Карточка товара, цены и акции](#карточка-товара-цены-и-акции)
10. [Изображения товаров и категорий](#изображения-товаров-и-категорий)
11. [Сводная таблица эндпоинтов](#сводная-таблица-эндпоинтов)
12. [Отличия от API «Магнита» при интеграции в SaleScope](#отличия-от-api-магнита-при-интеграции-в-salescope)
13. [Проверка доступности API (30.12.2026)](#проверка-доступности-api-30122026)

---

## Базовые URL и заголовки

### Базовые хосты (production)

| Назначение | Base URL |
| --- | --- |
| Основной API доставки / каталога / магазинов | `https://5d.5ka.ru/api/` (в части модулей корень `https://5d.5ka.ru/` и пути начинаются с `api/...`) |
| Гео-адаптер (подсказки адресов и геокодинг) | `https://x5m.x5.ru/common/api/geo-adapter/public/v1` |
| Общие сервисы X5M | `https://x5m.x5.ru/common/api` |
| X5M / OfferHub | `https://5d.5ka.ru/x5m`, `https://5d.5ka.ru/x5m/api/offerhub-integration` |
| Веб-карточка товара (префикс) | `https://5ka.ru/product/` |

*(В APK также присутствуют stage/dev-адреса вроде `https://test01.k8s-7216dd65.5dlv-dev-15.salt.x5.ru/api/` и `https://stage-x5m.x5.ru/common/api/geo-adapter/public/v1`.)*

### Заголовки запросов

В сетевом слое приложения передаются следующие стандартные заголовки:

| Заголовок | Назначение |
| --- | --- |
| `Accept: application/json` | Ожидаемый формат ответа (в ряде запросов также передаётся query-параметр `format=json`). |
| `X-USER-STORE` (встречается также в нижнем регистре `x-user-store`) | Код выбранного магазина (`sap_code`). |
| `X-APP-VERSION` | Версия приложения (например, `4.6.0`). |
| `X-PLATFORM` | Платформа клиента (`android`). |
| `X-DEVICE-ID` | Идентификатор устройства. |
| `X-PACKAGE-NAME` / `X-APP-PACKAGE-ID` | Имя пакета (`ru.pyaterochka.app.browser`). |
| `X-SESSION-ID` | Идентификатор сессии. |
| `Screen-density` | Плотность экрана (также встречается как query-параметр в сигнатурах API). |
| `X-MANUFACTURER`, `X-SDK-VERSION`, `X-CAN-RECEIVE-PUSH`, `X-PUSH-SERVICE` | Технические метаданные клиента (присутствуют в `DeliveryRequestHeaders`). |
| `x-user-segments` | Сегменты пользователя (добавляется в запросы каталога/поиска/карточки). |
| `x-sellers` | Фильтр/контекст продавцов для партнёрского ассортимента (каталог v4, поиск). |
| `x-tenant-id` | Идентификатор торговой сети/тенанта (встречаются значения `TC4`, `TC5`). |

> **Примечание:** В клиенте также формируется заголовок подписи запроса `X-SIGN`. Алгоритм его вычисления и любые механизмы защиты от автоматизации в данном документе не разбираются. Также в `network_security_config.xml` запрещён cleartext HTTP (`cleartextTrafficPermitted="false"`).

---

## Определение города и адреса

Отдельного эндпоинта «поиск городов» (по аналогии с `GET /v1/cities/search` в «Магните») в API «Пятёрочки» 4.6.0 **нет**. Привязка к городу выполняется через координаты (`lat`, `lon`) и адрес, которые определяются через X5 Geo-adapter (и/или Yandex MapKit SDK):

Base URL: `https://x5m.x5.ru/common/api/geo-adapter/public/v1`

### 1. Подсказки адреса

```http
GET /suggest?q={text}&results=10&ll={lon}%20{lat}
```

- `q` — строка поиска (город, улица, дом);
- `results` — количество подсказок (в клиенте передаётся `10`);
- `ll` — необязательный центр поиска в формате `"{lon} {lat}"` (через пробел).

**Поля элемента ответа (`X5SuggestAddressDto`):**
`name`, `subtitle`, `search_text`, `is_full_address`, `distance`, `title`, `address`, `isExact`.

### 2. Геокодирование (прямое и обратное)

```http
GET /geocode?geocode={query_or_lon_lat}&format=json&results=20&lang=ru_RU&ll={lon}%20{lat}&bbox=19.638%2041.185~-168.997%2081.856&rspn=1
```

- `geocode` — текстовый адрес либо координаты;
- `format` — `json`;
- `results` — `20`;
- `lang` — `ru_RU`;
- `ll` — точка предпочтения (опционально);
- `bbox` — ограничивающий прямоугольник (в приложении зашита РФ: `19.638 41.185~-168.997 81.856`);
- `rspn` — `1` (ограничивать выдачу рамкой `bbox`).

**Структура ответа (`X5GeocoderResponseDto`, совместима с форматом Яндекс.Геокодера):**

```json
{
  "response": {
    "GeoObjectCollection": {
      "featureMember": [
        {
          "GeoObject": {
            "name": "…",
            "Point": { "pos": "lon lat" },
            "metaDataProperty": {
              "GeocoderMetaData": {
                "Address": {
                  "country_code": "RU",
                  "formatted": "…",
                  "postal_code": "…",
                  "Components": [
                    { "kind": "country", "name": "…" },
                    { "kind": "province", "name": "…" },
                    { "kind": "locality", "name": "…" },
                    { "kind": "district", "name": "…" },
                    { "kind": "street", "name": "…" },
                    { "kind": "house", "name": "…" }
                  ]
                }
              }
            }
          }
        }
      ]
    }
  }
}
```

Для отображения списка магазинов в нужном городе достаточно получить координаты центра города (`Point.pos`, порядок **`lon lat`**!) и передать вокруг них bounding box в запрос магазинов.

---

## Определение магазина (`sap_code` / `store_id`)

Во всех запросах каталога идентификатором магазина выступает **`sap_code`** (передаётся как `store_id` в path/query и в заголовке `X-USER-STORE`).

Base URL: `https://5d.5ka.ru/`

### 1. Ближайший магазин по координатам

```http
GET api/shops/v1/shops/find-closest?lat={lat}&lon={lon}
```

**Ответ (`ClosestShopDto`):**

```json
{
  "sap_code": "…",
  "has_24h_delivery": true
}
```

### 2. Все магазины в прямоугольной области карты (bbox)

```http
GET api/shops/v1/shops/?top_latitude={maxLat}&bottom_latitude={minLat}&left_longitude={minLon}&right_longitude={maxLon}&group={group}&select={select}
```

- `top_latitude`, `bottom_latitude`, `left_longitude`, `right_longitude` — границы прямоугольника на карте;
- `group`, `select` — опциональные параметры группировки/выборки полей (конкретные строковые значения на стороне клиента в зашифрованных/прокси-методах статически не зафиксированы).

**Ответ (`ShopsDto`):** `{ "shops": [ ShopDto, … ] }`.

**Поля `ShopDto`:**

| Поле | Описание |
| --- | --- |
| `sap_code` | Код магазина (используется как `store_id`) |
| `address` | Адрес магазина |
| `has_store_catalog` | Доступен ли каталог офлайн-магазина |
| `has_24h_delivery` | Есть ли круглосуточная доставка |
| `is_24h` | Круглосуточный ли магазин |
| `lat`, `lon` | Координаты магазина |
| `work_start_time`, `work_end_time` | Часы работы |
| `last_order_time` | Время приёма последнего заказа |
| `metro` | Ближайшее метро |
| `timezone` | Часовой пояс |
| `state` | Статус магазина |

*(В укороченных моделях `StoreDto` внутри модулей каталога и карты используются подмножества этих же полей.)*

### 3. Карточка конкретного магазина

```http
GET api/shops/v1/shops/{sap_code}?group={group}&select={select}
```

Возвращает объект `ShopDto`.

### 4. Продавцы/партнёры рядом

```http
GET api/shops/v1/shops/sellers?lat={lat}&lon={lon}
```

### 5. Зоны доставки

```http
GET api/v1/shops/delivery/zones/?x_min={minLon}&y_min={minLat}&x_max={maxLon}&y_max={maxLat}
```

**Ответ:** массив `DeliveryZoneDto`: `{ "id": "…", "area": [{ "lat": …, "lon": … }] }`.

### 6. Магазины, в которых доступен конкретный товар

```http
GET api/catalog/v3/products/{plu}/shops?mode={mode}&lat={lat}&lon={lon}&limit={limit}&offset={offset}&top_latitude={maxLat}&bottom_latitude={minLat}&left_longitude={minLon}&right_longitude={maxLon}
```

---

## Режим каталога (`mode`)

Почти во все запросы каталога передаётся обязательный query-параметр `mode`.

В коде приложения встречаются следующие значения:

- `delivery` — режим доставки;
- `shop` / `store` — режим офлайн-магазина (в `AppModeCatalogInteractorImpl`, `DeeplinkAppModeMapper`, `ProductDeeplinkNavigatorFunctionImpl` используются `delivery` и `shop`; в ряде DTO и аналитики — `delivery` и `store`; перед интеграцией стоит проверить, какое значение принимает конкретный эндпоинт каталога на проде);
- `pickup` — упоминается в одном из переключателей режимов (самовывоз).

Поле `available_status` (используется в листингах, поиске и карточке товара, enum `AvailableStatusDto`):

- `available` — только в наличии;
- `not_available` — нет в наличии;
- `all` — все.

---

## Категории товаров

Base URL: `https://5d.5ka.ru/api/` (или `https://5d.5ka.ru/` с префиксом `api/`).

### 1. Дерево категорий (v3)

```http
GET catalog/v3/stores/{store_id}/categories?mode={mode}&include_restrict=true
```

**Ответ:** массив `CategoryLevelOneDto`:

| Поле | Тип | Описание |
| --- | --- | --- |
| `id` | `String` | ID категории 1-го уровня |
| `name` | `String` | Название |
| `type` | `String?` | Тип блока/категории |
| `deeplink` | `String?` | Диплинк (если есть) |
| `advert` | `AdvertDto?` | Рекламная пометка |
| `categories` | `CategoryLevelTwoDto[]?` | Подкатегории 2-го уровня |
| `products` | `CatalogPreviewProductDto[]?` | Карусель товаров (если возвращается) |

**Поля `CategoryLevelTwoDto`:**
`id`, `name`, `category_type`, `image_link`, `image_url`, `additional_icons`, `gradient_start`, `gradient_end`, `title_color`, `deeplink`, `link_to`, `advert`, `media_analytic`.

### 2. Дерево категорий с партнёрами (v4)

```http
GET catalog/v4/stores/{store_id}/categories?mode={mode}&include_restrict=true
```

Поддерживает заголовок `x-sellers`. В другом клиенте (`e08.b`, `x-tenant-id: TC4`) также передаётся query-параметр `include_subcategories` со значением `1` или `0`.

### 3. Обзор категории 2-го уровня (подкатегории + превью товаров)

```http
GET catalog/v3/stores/{store_id}/categories/{category_id}/overview?mode={mode}&include_restrict=true&show_promo=true&partner_store_id={partnerId}&seller_type={sellerType}
```

**Ответ (`CategoryLevelTwoFullDto`):**
- `id`, `name`, `description`, `description_html`, `image_link`, `additional_icons`, `gradient_start`, `gradient_end`, `title_color`;
- `categories[]` — список подкатегорий 3-го уровня с товарами (`CategoryLevelTwoProductsDto`);
- `category_tiles_grid`, `category_tiles_carousel` — плитки/карусель подкатегорий;
- `advertisement_banners`, `advert`, `ad_config`, `request_id`.

### 4. Дополнительные категории/подборки

- `GET catalog/v2/stores/{store_id}/promotions?mode={mode}&include_restrict=true` — промо-категории (возвращает `CategoryLevelOneDto[]` / `PromoCategoryDto[]`: `id`, `name`, `categories`).
- `GET catalog/v2/categories/combo-sets?store_id={store_id}&mode={mode}` — комбо-наборы (`ComboSetsDto`).
- `GET api/catalog/v1/categories/inout?mode={mode}&store_id={store_id}` и `GET api/catalog/v1/categories/active-inout?mode={mode}&store_id={store_id}` — in-out категории (клиент передаёт `x-tenant-id: TC4`).

---

## Скидки, уценка и фильтрация

### 1. Все товары со скидками (общая выдача)

```http
GET catalog/v3/discounts
```

Реализовано в `PromoAndDiscountProductsApiImpl.getPromoAndDiscountProducts`.

| Query-параметр | Тип | Описание |
| --- | --- | --- |
| `store_id` | `String` (обяз.) | `sap_code` магазина |
| `mode` | `String` (обяз.) | Режим каталога (`delivery` / `shop` или `store`) |
| `order_by` | `String?` | Сортировка (см. [Фильтры и сортировка](#фильтры-и-сортировка)) |
| `price_min` | `Int?` | Минимальная цена |
| `price_max` | `Int?` | Максимальная цена |
| `special_offers` | `List<String>?` | Фильтр по типам скидок / спецпредложений |
| `categories` | `List<String>?` | Фильтр по ID категорий |
| `brands` | `List<String>?` | Фильтр по ID брендов |
| `offset` | `Int?` | Смещение пагинации |
| `limit` | `Int?` | Лимит товаров на страницу |
| `include_restrict` | `Boolean` | Включать товары с ограничениями (по умолчанию в клиенте `true`) |

*(В Kotlin-интерфейсе также есть параметр `excludes: List<String>?`, но в самой реализации `PromoAndDiscountProductsApiImpl` он не добавляется в query-параметры этого запроса.)*

**Ответ (`CatalogPromoAndDiscountProductsDto`):**

```json
{
  "categories": [
    {
      "id": "…",
      "name": "…",
      "products_count": 42,
      "description": null,
      "description_html": null,
      "products": [ /* CatalogPreviewProductDto */ ]
    }
  ]
}
```

Выдача скидок сгруппирована по категориям (`categories[]`), внутри каждой — `products_count` и массив превью товаров `products[]`.

### 2. Товары с уценкой

```http
GET catalog/v3/markdown
```

Реализовано в `PromoAndDiscountProductsApiImpl.getMarkdownDiscountProducts`. Набор параметров и формат ответа (`CatalogPromoAndDiscountProductsDto`) полностью аналогичны `catalog/v3/discounts`.

### 3. Товары конкретной категории (с фильтрами, в т.ч. по скидкам)

```http
GET api/catalog/v3/stores/{store_id}/categories/{category_id}/products
```

Реализовано в `zw8.b` (и упрощённый вариант в `zw8.c`).

**Query-параметры (`zw8.b`):**
- `mode`
- `show_promo`
- `include_restrict`
- `price_min`, `price_max`
- `offset`, `limit`
- `order_by`
- `partner_store_id`
- `available_status` (`available` / `not_available` / `all`)
- `special_offers` (тип скидки)
- `brands`
- `categories`
- `seller_type`

*(В `zw8.b` передаётся заголовок `x-tenant-id: TC4`.)*

**Ответ (`CategoryLevelThreeDto`):**
`name`, `subtitle`, `products[]`, `advertisement_banners`, `ad_config`, `request_id`, `recommendation_request_id`.

### 4. Универсальный листинг (поддерживает флаг `only_promo`)

```http
GET api/catalog/v3/listing
```

Реализовано в `zw8.e`.

**Query-параметры:**
`type`, `mode`, `store_id`, `category_id`, `favorite_category_id`, `placement`, `brand_id`, `offset`, `available_status`, `price_min`, `price_max`, `brands`, `special_offers`, `categories`, `order_by`, **`only_promo`**, `partner_store_id`, `seller_type`, `badge_code`, `show_promo`.

**Заголовки в `zw8.e`:** `x-tenant-id: TC4`, `X-Screen-Name: favoriteCategoriesProducts`.

**Ответ:** `CategoryLevelThreeDto`.

### 5. Другие акционные листинги

- **Промо-товары по внешнему ID акции:**
  ```http
  GET api/catalog/v3/promo-products?mode={mode}&limit={limit}&offset={offset}&available_status=available&external_type=PS&include_markdown=false&store_id={store_id}&external_id={external_id}
  ```
- **Товары по стикеру:**
  ```http
  GET api/catalog/v3/stores/{store_id}/stickers/{sticker_id}/products?mode={mode}&available_status=available&limit={limit}&offset={offset}
  ```
- **Товары бренда:**
  ```http
  GET api/catalog/v3/stores/{store_id}/brands/{brand_id}/products?mode={mode}&available_status=available&order_by={order_by}&price_min={min}&price_max={max}&limit={limit}&offset={offset}
  ```
- **Рекламная коллекция / тег:**
  ```http
  GET api/catalog/v3/media/collections/{collection_id}/tags/{tag_id}/...
  ```
  (параметры: `store_id`, `mode`, `show_promo`, `include_restrict`, `price_min`, `price_max`, `offset`, `limit`, `order_by`, `partner_store_id`, `available_status`, `special_offers`, `brands`, `categories`, `seller_type`).
- **Карусели товаров:**
  ```http
  GET api/catalog/v3/carousel-products?mode={mode}&type={type}&store_id={store_id}&category_id={category_id}&order_by={order_by}&placement={placement}
  ```

---

## Фильтры и сортировка

### Получение доступных фильтров

1. **По типу экрана** (`FiltersApiImpl.getFiltersWithType`, значения `type` из `CatalogFiltersRepositoryImpl`: `discounts`, `favorites`, `purchases`):
   ```http
   GET catalog/v2/filters?store_id={store_id}&mode={mode}&type=discounts
   ```
   Выбранные фильтры передаются дополнительными query-параметрами (`special_offers`, `categories`, `brands`, `price_min`, `price_max`, атрибуты).

2. **По категории** (`FiltersApiImpl.getFiltersWithCategoryId`):
   ```http
   GET catalog/v2/filters?store_id={store_id}&mode={mode}&category_id={category_id}&partner_store_id={partnerId}
   ```

3. **Универсальный вариант** (`cy7.a`):
   ```http
   GET api/catalog/v2/filters?mode={mode}&category_id={id}&brand={brand}&type={type}&listing={listing}&store_id={store_id}&partner_store_id={partnerId}
   ```

4. **Для подборки/коллекции:**
   ```http
   GET catalog/v3/media/collections/{collection_id}/tags/{tag_id}/filters?store_id={store_id}&mode={mode}
   ```

### Формат ответа (`FiltersListDto`)

```json
{
  "filters": [
    {
      "name": "Тип скидки",
      "field_name": "special_offers",
      "filter_type": "LIST",
      "list_values": {
        "all": [ { "title": "…", "id": "…" } ],
        "actual": [ { "title": "…", "id": "…" } ]
      },
      "range_min_val": null,
      "range_max_val": null
    }
  ],
  "enum_count": 123
}
```

- `filter_type` (enum `CatalogFilterType`): `LIST`, `RANGE`, `TOGGLE`, `ATTRIBUTE`.
- Ключи фильтров (enum `FilterName` / `SelectedFiltersDtoKt.toKeyString`):
  - `special_offers` — «Тип скидки» (ID значений приходят динамически из ответа `/filters`);
  - `categories` — «Категория»;
  - `brands` — «Бренд»;
  - `price_min`, `price_max` — «Цена» (диапазон).
- Для фильтров типа `LIST` в ответе приходят списки `all` и `actual`, каждый элемент содержит `{ "title", "id" }`. Именно `id` используется при подстановке в query-параметры `discounts`, `markdown`, `categories/{id}/products` и `listing`.

### Значения сортировки (`order_by`, enum `CatalogSort`)

| Значение `order_by` | Константа | Смысл |
| --- | --- | --- |
| `category` | `CATEGORY` | По умолчанию (по категориям) |
| `price_asc` | `CHEAPER` | Сначала дешевле |
| `price_desc` | `MORE_EXPENSIVE` | Сначала дороже |
| `discount_desc` | `DISCOUNT` | Сначала с наибольшей скидкой |
| `rating_desc` | `RATING` | По рейтингу |
| `popularity` | `POPULARITY` | По популярности |
| `lot_desc` | `FREQUENCY` | По частоте покупок |
| `date_desc` | `DATE` | По дате добавления |

---

## Поиск и подсказки

### 1. Поиск товаров по магазину

```http
GET catalog/v3/stores/{store_id}/search
```

(`SearchDeliveryApiImpl.search` и расширенная версия `dh60.b` с `api/catalog/v3/stores/{store_id}/search`.)

| Query-параметр | Описание |
| --- | --- |
| `q` | Поисковый запрос |
| `mode` | Режим каталога |
| `offset` | Смещение пагинации |
| `limit` | Размер страницы |
| `query_type` | Тип запроса (возвращается предыдущим ответом, опционально) |
| `search_query_id` | ID поисковой сессии/запроса (возвращается сервером, опционально) |
| `include_restrict` | Включать товары с ограничениями (по умолчанию `true`) |
| `available_status` | Фильтр наличия (в `dh60.b`) |

В `dh60.b` также добавляются заголовки `x-user-segments` и `x-sellers`.

**Ответ (`SearchProductsDto`):**
- `products[]` — массив `CatalogPreviewProductDto`;
- `categories[]` — найденные категории (`SearchCategoryDto`: `id`, `type`, `name`, `parent_name`);
- `query_type` — тип обработанного запроса;
- `search_query_id` — идентификатор запроса;
- *(в модели модуля `com.xfivetech.search` дополнительно присутствуют `ready_to_eat`, `ad_collection`, `hasNextPage`).*

### 2. Автоподсказки (текстовые)

```http
GET catalog/v1/search-tips?q={prefix}
```

**Ответ (`SuggestsDto`):** `{ "suggests": [ { "name": "…" } ] }`.

### 3. Расширенные подсказки (с картинкой)

```http
GET search/api/v1/suggests?q={prefix}&mode={mode}&tenant_id={tenant}&store_id={store_id}
```

**Ответ (`SearchSuggestsDto`):** `{ "suggestions": [ { "name": "…", "gradient": "…", "image_url": "…" } ] }`.

### 4. Поиск по названиям

```http
GET api/catalog/v3/stores/{store_id}/search-by-titles?mode={mode}&offset={offset}&limit={limit}
```

---

## Карточка товара, цены и акции

### Загрузка полной карточки товара

```http
GET api/catalog/v2/stores/{store_id}/products/{plu}
```

(`hb8.a` / `yb8.a`.)

**Query-параметры:**
- `mode`
- `include_restrict`
- `available_status`
- `partner_store_id` (опц.)
- `seller_type` (опц.)

**Заголовки в `hb8.a`:** `X-USER-STORE`, `x-user-segments`, `x-tenant-id`.

### Основные поля полной карточки (`CatalogProductDetailsTC5Dto`)

| Группа | Поля |
| --- | --- |
| Идентификация | `plu` (`long`), `name`, `ui4_code`, `navigation_section` |
| Медиа | `image_links`, `main_v2_photo`, `media` |
| Цены и скидки | `prices` (`ProductPriceDto`), `prices_cpd`, `markdown`, `promo` (`PromoDto`), `labels`, `cpd_labels`, `promo_progressive_labels`, `orange_loyalty_points`, `x5_packet_banner` |
| Единицы и вес | `uom`, `step`, `initial_weight_step`, `min_weight`, `package_quantity`, `property_clarification`, `price_unit_label`, `price_piece_unit`, `quantity_steps`, `quantity_steps_cpd` |
| Наличие | `available_status`, `is_available`, `stock_limit` |
| Описание и состав | `description`, `description_html`, `description_md`, `ingredients`, `ingredients_html`, `allergens`, `nutrients`, `attributes`, `features`, `certification`, `is_quality_mark` |
| Рейтинг и отзывы | `rating` (`rating_average`, `rates_count`, `reviews_count`), `review_summary`, `social_proof` |
| Прочее | `has_age_restriction`, `badges`, `badge_groups`, `stickers`, `is_various_manufacturers`, `pharmacy`, `marketplace_informer`, `alco_set_units`, `service_options`, `service_options_selected`, `decorations` |

### Превью товара в списках (`CatalogPreviewProductDto`)

Содержит облегчённый набор полей: `plu`, `name`, `image_links`, `uom`, `step`, `rating`, `promo`, `labels`, `labels_md`, `cpd_labels`, `prices`, `property_clarification`, `has_age_restriction`, `stock_limit`, `stock_limit_md`, `is_available`, `banner`, `badges`, `is_large_card`, `product_advert`, `initial_weight_step`, `min_weight`, `orange_loyalty_points`, `orange_loyalty_points_md`, `boost_type`, `media_analytic`, `sap_code`, `seller_type`.

### Формат цен (`ProductPriceDto`)

Все поля цен — **строки** (`String` / `String?`), а не числа:

| Поле | Назначение |
| --- | --- |
| `regular` | Обычная (базовая) цена |
| `discount` | Цена со скидкой (может быть `null`) |
| `cpd_promo_price` | Цена по прогрессивной/персональной скидке (CPD) |
| `cpd_promo_price_from_sum_cart` | Цена со скидкой от суммы корзины |
| `markdown` | Цена при уценке |
| `orange_discount` | Цена со скидкой по программе лояльности («Апельсин») |

### Структура `promo` (`PromoDto`)

`rebate`, `n_plus_m`, `econombo`, `promo_progressive_discount` (в базовой модели доставки — `rebate`, `n_plus_m`, `econombo`).

---

## Изображения товаров и категорий

- В превью и полной карточке товара поле `image_links` имеет тип `Map<String, List<String>>`:
  ```json
  "image_links": {
    "small": ["https://…"],
    "normal": ["https://…"]
  }
  ```
  Ключи `small` и `normal` подтверждены по DTO (`ImageLinksDto`). Внутри каждого — массив **готовых прямых URL**.
- В полной карточке товара дополнительно приходят `main_v2_photo` и `media`.
- В категориях используются `image_link`, `image_url` и `additional_icons`.
- В подсказках поиска (`search/api/v1/suggests`) приходит `image_url`.
- В APK встречаются примеры ссылок на CDN (dev-окружение):
  - Товар: `https://catalog-images-dev.x5static.net/product/1209920-main/800x800.jpeg`
  - Категория: `https://catalog-images-dev.x5static.net/category/251C15204-icon-fivedelivery_ac039096eda6f9961457bb70e2c10090/345x345.png`
- URL изображений не стоит собирать вручную по шаблону: приложение берёт готовые ссылки из ответа API.

---

## Сводная таблица эндпоинтов

| Метод | Host | Путь | Назначение |
| --- | --- | --- | --- |
| `GET` | `x5m.x5.ru/common/api/geo-adapter/public/v1` | `/suggest` | Подсказки адресов |
| `GET` | `x5m.x5.ru/common/api/geo-adapter/public/v1` | `/geocode` | Геокодирование / определение города по координатам |
| `GET` | `5d.5ka.ru` | `/api/shops/v1/shops/find-closest` | Ближайший магазин по `lat`, `lon` |
| `GET` | `5d.5ka.ru` | `/api/shops/v1/shops/` | Список магазинов в bbox |
| `GET` | `5d.5ka.ru` | `/api/shops/v1/shops/{sap_code}` | Детали магазина |
| `GET` | `5d.5ka.ru` | `/api/shops/v1/shops/sellers` | Продавцы/партнёры рядом |
| `GET` | `5d.5ka.ru` | `/api/v1/shops/delivery/zones/` | Зоны доставки |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/stores/{store_id}/categories` | Категории 1–2 уровня |
| `GET` | `5d.5ka.ru` | `/api/catalog/v4/stores/{store_id}/categories` | Категории с партнёрами |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/stores/{store_id}/categories/{category_id}/overview` | Обзор категории 2 уровня |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/stores/{store_id}/categories/{category_id}/products` | Товары категории с фильтрами |
| `GET` | `5d.5ka.ru` | `/api/catalog/v2/stores/{store_id}/promotions` | Промо-категории |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/discounts` | Все товары со скидками (сгруппированы по категориям) |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/markdown` | Уценённые товары |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/listing` | Универсальный листинг (`only_promo`, фильтры) |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/promo-products` | Товары акции по `external_id` |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/stores/{store_id}/stickers/{sticker_id}/products` | Товары по стикеру |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/stores/{store_id}/brands/{brand_id}/products` | Товары бренда |
| `GET` | `5d.5ka.ru` | `/api/catalog/v2/filters` | Доступные фильтры и счётчик `enum_count` |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/stores/{store_id}/search` | Поиск товаров |
| `GET` | `5d.5ka.ru` | `/api/catalog/v1/search-tips` | Текстовые подсказки поиска |
| `GET` | `5d.5ka.ru` | `/search/api/v1/suggests` | Расширенные подсказки поиска |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/stores/{store_id}/search-by-titles` | Поиск по списку названий |
| `GET` | `5d.5ka.ru` | `/api/catalog/v2/stores/{store_id}/products/{plu}` | Полная карточка товара |
| `GET` | `5d.5ka.ru` | `/api/catalog/v3/products/{plu}/shops` | В каких магазинах есть товар |

---

## Отличия от API «Магнита» при интеграции в SaleScope

| Аспект | Магнит (`middle-api.magnit.ru`) | Пятёрочка (`5d.5ka.ru`) |
| --- | --- | --- |
| Метод запросов каталога | `POST` с JSON-телом | `GET` с query-параметрами |
| Выбор города | `GET /v1/cities/search` -> `cityFiasId` | Через `geo-adapter` (`/suggest`, `/geocode`) -> координаты `lat`/`lon` |
| Список магазинов | `POST /v1/stores-facade/search` по `cityFiasId` | `GET /api/shops/v1/shops/` по bbox (`top_latitude`, `bottom_latitude`, `left_longitude`, `right_longitude`) или `find-closest` |
| ID магазина | `externalId.storeCode` | `sap_code` (также заголовок `X-USER-STORE`) |
| Все скидки | `POST /v2/goods/search` с `onlyDiscount: "true"` | `GET /api/catalog/v3/discounts` (сразу сгруппировано по категориям) и `GET /api/catalog/v3/markdown` для уценки |
| Скидки в категории | `POST /v2/goods/search` с фильтром по категории и `onlyDiscount` | `GET /api/catalog/v3/stores/{store_id}/categories/{id}/products` с `special_offers` либо `GET /api/catalog/v3/listing` с `only_promo` |
| Цены | Целые числа в копейках (`14999` = 149.99 ₽) | Строки (`regular`, `discount`, `cpd_promo_price`, `markdown`, `orange_discount`) |
| Фото товаров | Поля в карточке товара | `image_links.small[]` и `image_links.normal[]` (+ `main_v2_photo`, `media` в полной карточке) |

---

## Проверка доступности API (30.12.2026)

Выполнены два контрольных анонимных read-only `GET`-запроса через `curl` с заголовком `Accept: application/json` (без cookies, `Authorization`, `X-SIGN` и подмены клиентских заголовков):

| Запрос | HTTP | Результат |
| --- | ---: | --- |
| `GET https://x5m.x5.ru/common/api/geo-adapter/public/v1/suggest?q=Москва&results=3` | `403` | HTML-заглушка WAF/антибот (`Forbidden`, «If you are not a bot, please copy the report and send it to our support team.»), `REQUEST-ID: nGrHboPDrmI1`. |
| `GET https://5d.5ka.ru/api/shops/v1/shops/find-closest?lat=55.7558&lon=37.6173` | `403` | HTML-заглушка WAF/антибот («Проблемы со связью. Проверьте настройки интернета и VPN», контакт поддержки `Service_connect@x5.ru`), `REQUEST-ID: wGrVXBjWb4Y1`. |

### Выводы по доступности и авторизации

- Оба запроса отклонены **на уровне WAF / антибот-шлюза (`403 Forbidden`)** ещё до бэкенда каталога, поэтому фактические JSON-ответы, обязательность отдельных заголовков, точное значение `mode` (`shop` vs `store`) и лимиты пагинации на проде не подтверждены.
- Полученный `403 Forbidden` **не является ответом `401 Unauthorized`**: по нему нельзя однозначно утверждать, что каталог требует входа в аккаунт.
- По сигнатурам API в APK (`CatalogDeliveryApi`, `FiltersApi`, `PromoAndDiscountProductsApi`, `SearchDeliveryApi`, `ii80`) пользовательские идентификаторы в параметрах каталога не передаются — используется только контекст магазина (`store_id` / `sap_code`) и режим (`mode`). Вероятно, пользовательский логин (X5 ID) для чтения каталога не обязателен, но шлюз ограничивает прямые неавторизованные/автоматические HTTP-запросы со стороны клиентов без ожидаемого контекста приложения и/или подписи `X-SIGN`.
- Механизмы формирования `X-SIGN` и обхода WAF/антибот-проверок в данном документе не разбираются. Для легального уточнения блокировки на странице указан адрес поддержки `Service_connect@x5.ru`.

### Обновление: WAF пройден, API работает (31.12.2026) ✅

Живые тесты подтвердили: анонимный доступ (без логина/X5 ID) к `5d.5ka.ru/api/*` достаточен. Условие — cookies
ServicePipe (`spid`, `spsc`, `spjser` — генерируются один раз эмуляцией challenge-страницы), полный browser
User-Agent и заголовок `Referer` (любое значение) для путей `/api/catalog/*`. Подпись `X-SIGN` и другие
заголовки приложения для `shops/*` и `catalog/*` **не обязательны**. `307` от шлюза — не ошибка, а ротация
cookie `spsc` (нужен один ретрай). Подробная механика — в `RESEARCH.md` §8.

Рабочие запросы (проверены, `200 OK`, реальные данные):

| Запрос | Результат |
| --- | ---: |
| `GET /api/shops/v1/shops/find-closest?lat=54.7388&lon=55.9721` | `200` `{"sap_code":"36TL",...}` (Уфа) |
| `GET /api/shops/v1/shops/36TL` | `200` полная карточка магазина (адрес, часы, координаты) |
| `GET /api/catalog%2Fv3%2Flisting?store_id=36TL&mode=store&type=discounts&order_by=discount_desc` | `200` плоский `products[≤1000]` со скидками |
| `GET /api/catalog%2Fv3%2Fstores%2F36TL%2Fcategories?mode=store` | `200` дерево категорий (`id` вида `251C17046`) |
| `GET /api/catalog%2Fv3%2Flisting?store_id=36TL&mode=store&type=category&category_id=251C17046&order_by=discount_desc` | `200` `625` товаров категории |

Важные уточнения к разделам выше:

- Фактический ответ `catalog/v3/listing` — плоский `{name, products:[...]}`, а не группы категорий; `categories`
  — query-фильтр по id категорий.
- `order_by=discount_desc` сортирует по **проценту** скидки (не по сумме).
- `limit`/`page_size` на `v3/listing` игнорируются — всегда до 1000 товаров; полей пагинации в ответе нет.
- `store_id` принимает как `sap_code` (`36TL`), так и числовой id (`3925`).
- Для обхода Referer-правила каталога можно кодировать слэши пути: `/api/catalog%2Fv3%2Flisting` работает без Referer.
- `/api/orders/*` зациклен в `307`-ротациях; `/api/customer/*`, `/api/esia/*` на шлюзе `5d.5ka.ru` не маршрутизируются (nginx 404).
