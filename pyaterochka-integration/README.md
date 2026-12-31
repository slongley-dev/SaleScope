# Пятёрочка (5ka.ru) — материалы для интеграции

API-шлюз: `https://5d.5ka.ru/api/` — те же эндпоинты, что у мобильного приложения v4.6.0.
Доступ анонимный (без токенов и подписи запросов), но требует cookies ServicePipe,
полный User-Agent и Referer (или %2F-путь) для `/api/catalog/*`.

## С чего начать

1. **`discounts-guide.md`** — основной документ: сценарий «магазин → скидки → категории →
   скидки категории», правила антибот-шлюза, фильтры, полная карточка товара, примеры на
   Python и curl, таблица «симптом → решение».
2. **`pya_client.py`** — рабочий клиент-библиотека (cookies, авто-ротация `spsc` при 307,
   методы `find_closest`, `shop_card`, `store_discounts`, `category_tree`, `category_discounts`,
   `price_info`). Запуск для проверки: `python3 pya_client.py 54.7388 55.9721`.
3. **`pyaterochka-api.md`** — справочник по остальным эндпоинтам (поиск, фильтры, карточка
   товара, геоадаптер).
4. **`guide_demo.py`** — минимальный сценарий на `requests` (подставить cookies).

## Cookies

- Текущий jar — в `sp_cookies.txt` (обновляется клиентами автоматически; живут долго,
  но привязаны к IP-адресу генерации).
- Если cookies протухли: `node sp_challenge.js` (нужен `sp_checkjs.js` рядом) — перегенерирует
  jar без браузера и перезапишет `sp_cookies.txt`.

## Быстрая проверка живости

```bash
python3 pya_client.py 54.7388 55.9721   # Уфа: магазин, скидки, категории
```

## Локальный провайдер без ServicePipe на клиенте

Если не хотите тащить cookies/Referer/307 в свой код — поднимите `local_provider/server.py`:
он зеркалирует эндпоинты `5d.5ka.ru` на `http://127.0.0.1:8787/api/` и сам обходит WAF
(cookies, UA, Referer, 307-ротация, авто-регенерация cookies при 403, кэш 15 мин).
Клиенту достаточно сменить base URL. Подробности: `local_provider/README.md`,
проверка: `cd local_provider && python3 test_provider.py`.
