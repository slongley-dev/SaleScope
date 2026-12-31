# Статус исследования: Pyaterochka 4.6.0 (X-SIGN и API-клиент)

Дата фиксации: 2026-12-31.
APK: `ru.pyaterochka.app.browser`, versionName `4.6.0`, versionCode `105272145`.
Пакеты обфусцированы (`defpackage.*`), r8-map-id `b0a0e9b795676706c543ba8ccaa243d6d5a037847c8301ee587568a0cca0d9a8`.

Инструментарий: jadx 1.5.1 (`/tmp/opencode/jadx`).
- `/tmp/opencode/jadx-full/sources` — все dex, обычная декompиляция.
- `/tmp/opencode/jadx-bad/sources` — `classes.dex` + `classes5.dex` с `--show-bad-code` (основной источник по подписанту).
- Извлечённый APK: `/home/longley/Projects/apk_test/124-pyaterochka-ru-4.6.0-Wildroid.ru/`.

Легенда статусов: ✅ подтверждено кодом · ⚠️ рабочая гипотеза (не подтверждена полностью) · ❓ не решено · ❌ отвергнуто.

---

## 1. Подтверждённые факты

### 1.1 Заголовки запроса (интерцептор)
- ✅ `tv.java` (jadx-full, case 14, строки 285–304) добавляет заголовки:
  `X-SIGN`, `X-DEVICE-ID`, `X-PLATFORM` (= `tky.c()`), `X-APP-VERSION` (= `tky.e()`),
  `X-PACKAGE-NAME`, `Screen-density` (= `fg1.a`), `X-SESSION-ID` (только если non-null).
- ✅ Конструктор `tv(sign, deviceId, rky, fg1, sessionId)` — 5 аргументов, строка 673.
- ✅ `tky.c()` = `"Android/" + Build.VERSION.RELEASE` (`tky.java:81–83`).
- ✅ `tky.e()` = `PackageInfo.versionName` = `"4.6.0"` (`tky.java:89–96`).

### 1.2 Цепочка подписи (полный путь вызовов)
- ✅ `m52.G()` (`m52.java:93`) → `k7a` («HeadersInterceptor») → корутина `xia` на каждый запрос
  → `msk.a(url, method, deviceId, continuation)`.
- ✅ Реализации `msk`: `mie` (состояние `lie`) и `psk` (состояние `osk`) — дубликаты с тем же секретом.
  Создаются как `new mie(rky, secret)` / `new psk(rky, secret)`: `hj80.java:36`, `ro.java:291`, `zl5.java:331`.
- ✅ Секрет HMAC (32 символа): `<REDACTED_SECRET>` (закрыт по требованию; найден в указанных трёх файлах).
- ✅ `xia.java:60–74`:
  - `request_url = uc1.l(scheme, "://", xld0.a, yld0.d(xld0))` — **без query-строки и без порта**;
  - `device_id = fhj.invoke()` (fallback: `r3f.b()`, `xia.java:90–94`);
  - `request_method = chmVar.b.a` — строка HTTP-метода (`igm`, поле `a`).
- ✅ `uc1.l(a,b,c,d) = a+b+c+d` (`uc1.java:85–87`).
- ✅ `yld0.d(xld0)` = путь из сегментов `xld0.h`, склеенных через `/` (пусто → `""`, один пустой → `"/"`; `yld0.java:192–196`).
- ✅ Поля `xld0` (`xld0.java:10–22`): `a` = host (String), `c` = port (int), `d` = scheme (`amd0`: http/80, https/443),
  `h` = сегменты пути, `j` = query, `g` = fragment.

### 1.3 Payload подписи
- ✅ `kie.java`, case 0 (строки 50–60) + `efa.java`: payload — `LinkedHashMap` в порядке вставки:
  1. `device_id` — строка (`xjo.c`, примитив со `isString=true`);
  2. `timestamp` — long (`efa.a(long)` → `xjo.b`, числовой примитив);
  3. `sdk_version` — `tky.e()` (= `"4.6.0"`);
  4. `request_url` — строка;
  5. `request_method` — строка.
- ✅ `dag0.J` (`dag0.java:163–179`): `efa`-map копируется (`xpr.putAll`) в `JsonObject` **с сохранением порядка ключей**;
  промежуточный header: `lvl(alg=null, typ="JWT", kid=null)`.
- ✅ `timestamp` = **Unix-секунды**: `oyn.now()` / `ihn.a.now()` → `fhn.a(System.currentTimeMillis())`,
  где `fhn.a(long)` делит ms на 1000 (`fhn.java`, `oyn.java:9–14`).

### 1.4 Header подписи и криптография
- ✅ `ve1.I`: финальный header = `lvl(HS256, "JWT", kid=null)`; результат `nn80.a` — `lgx(sigBytes, signInputBytes)`;
  итог: `f6o(header, payload, new String(signInputBytes, UTF-8), sigBytes)`.
- ✅ `nn80.a` (jadx-bad):
  - `headerJson = bo70.a.d(lvl.serializer(), header)` → UTF-8 байты (`zda0.q`) → base64 (`er3.a`);
  - `signInput = b64(header) + "." + b64(payload)` → UTF-8 байты;
  - Mac: алгоритм по ordinal `jo0` (1–4 → `kp50.a`, 5–8 → `lp50.a`, 9–12 → `qp50.a`, 13 → ошибка);
  - ключ Mac инициализируется из `y5d.P(secret, jo9.a)`; `doFinal()` → подпись; возвращается `lgx(sig, signInputBytes)`.
- ✅ `f6o.toString()` = `signInput + "." + zq3.b(er3.a, sigBytes)` — т.е. **три части через точку**:
  `base64url(header).base64url(payload).base64url(HMAC)`; `mie.a` возвращает именно эту строку → `X-SIGN`.
- ✅ `jo9.a` = `Charset.forName("UTF-8")` (`jo9.java`).
- ✅ `zda0.o(byte[])` = `new String(bytes, UTF-8)` (подтверждено ранее, `zda0.java`).
- ✅ Base64 = **URL-safe без паддинга**: `zq3.h = new zq3(true, false, -1, PRESENT)`; `er3.a = zq3.h.d(ABSENT)`
  (`zq3.java:61–64`, `er3.java`); `zq3.b(zq3, byte[]) → String`.
- ✅ `lgx` = пара `(a = подпись, b = вход подписи)` (`lgx.java`).
- ✅ `msd0` = держатель `(header, payload)`; `bo70` — небольшой класс-конфигурация.
- ✅ Встроены: kotlinx.serialization (`Json`, сгенерированные сериализаторы) и jwt-kt
  (дескриптор `"com.appstractive.jwt.Header"` в `kvl.java`; `jo0` = enum алгоритмов HS256…ES512).

### 1.5 Сериализатор header (`kvl.java`)
- ✅ `kvl` — сгенерированный сериализатор `com.appstractive.jwt.Header`: поля `alg` (idx 0), `typ` (idx 1), `kid` (idx 2).
- ✅ `serialize`: `alg` кодируется условно (`b.p(descriptor) || alg != HS256`);
  `typ` — вызов `b.z(descriptor, 1, str)` **без условия** в деcompiled-виде;
  `kid` — условно (`b.p(descriptor) || kid != null`).
- ✅ `stb.p(SerialDescriptor)` — default-метод интерфейса (`stb.java:28`, default → `true`);
  фактически переопределён в `u1a0`/`l7` → `encodeDefaults` (§1.7).

### 1.6 Json-конфигурация подписи (`bo70.a`)
- ✅ `bo70.a = nlo.a(new im70((byte) 1))`: Json строится из дефолтного (`rio.d`) через билдер `hjo`.
- ✅ `im70` case 1 выставляет флаги билдера: `d=true, c=true, b=false, a=true` (`im70.java`).
- ✅ `nlo.a` валидирует prettyPrint/indent и пересобирает `jjo` из `hjo` (identity-маппинг полей).
- ✅ `prettyPrint` (`hjo.e`) не затрагивается `im70` case 1 → остаётся дефолтным.

### 1.7 Final header JSON (закрыт вопрос §3.1)
- ✅ `stb.p(SerialDescriptor)` — default-метод (возвращает `true`), но **переопределён** в кодировщиках:
  `u1a0.p()` / `l7.p()` возвращают `this.f.a` = `jjo.a` = **encodeDefaults** (`u1a0.java:339–345`, `l7.java:341–345`).
- ✅ Маппинг `hjo` (JsonBuilder) → `jjo` (JsonConfiguration) через конструктор `hjo(rio)` и `nlo.a`:
  - `hjo.a`=encodeDefaults, `hjo.b`=explicitNulls, `hjo.c`=ignoreUnknownKeys, `hjo.d`=isLenient,
    `hjo.e`=prettyPrint, `hjo.f`=prettyPrintIndent, `hjo.g`=coerceInputValues, `hjo.h`=classDiscriminator,
    `hjo.i`=classDiscriminatorMode, `hjo.j`=useAlternativeNames, `hjo.k`=decodeEnumsCaseInsensitive,
    `hjo.l`=allowTrailingComma, `hjo.m`=allowComments, `hjo.n`=allowSpecialFloatingPointValues,
    `hjo.o`=allowStructuredMapKeys, `hjo.p`=useArrayPolymorphism, `hjo.r`=exceptionsWithDebugInfo
    (`hjo.java`, `nlo.a` → `new jjo(a,c,d,o,e,b,f,g,p,h,n,j,null,k,l,m,i,r)`).
- ✅ `im70` case 1 для `bo70.a`: `hjo.d=true` → `jjo.c`=isLenient=true; `hjo.c=true` → `jjo.b`=ignoreUnknownKeys=true;
  `hjo.b=false` → `jjo.f`=**explicitNulls=false**; `hjo.a=true` → `jjo.a`=**encodeDefaults=true**.
  prettyPrint/indent не затрагиваются → default (false, "    ").
- ✅ `lvl` = `com.appstractive.jwt.Header` (метаданные `lvl.java`: module `jwt-kt`, поля `alg`/`typ`/`kid`).
  Синтетический конструктор `lvl(int, jo0, String, String, zn70)`: `(i&1)==0 ? HS256 : alg` — если alg не передан,
  подставляется `jo0.HS256`; kid: `(i&4)==0 ? null : kid`. т.е. `alg` никогда не null.
- ✅ `ve1.I` (jadx-full, байт-код): финальный header = `new lvl(alg=jo0 из kn80.b, typ=r6.a.b, kid=null)`;
  при `kn80.b == null` → "No algorithm configured". Значит `alg` = HS256, `typ` = "JWT", `kid` = null.
- ✅ `u1a0.i(descriptor, idx, serializer, value)` (encodeNullable Serializable):
  `if (obj != null || this.f.f) super.i(...)` — `this.f` = конфигурация Json; при `explicitNulls=false`
  и null-значении элемент **пропускается** (`u1a0.java:201–207`).
- ✅ **Итог: header JSON = `{"alg":"HS256","typ":"JWT"}`** (порядок: alg, typ; kid пропущен; prettyPrint=false).
  Base64url: `eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9`.

### 1.8 Mac-алгоритм и ключ подписи (закрыт вопрос §3.2, §3.3)
- ✅ `zdo.a.a(poc, byte[])`: маппинг hash-алгоритма → имя KeySpec:
  `ip50`→"SHA1", `jp50`→"SHA224", `kp50`→"SHA256", `lp50`→"SHA384", `qp50`→"SHA512",
  `mp50/np50/op50/pp50`→"SHA3-*"; итог: `new SecretKeySpec(bArr, "Hmac".concat(name))`
  → для `kp50` (HS256) ключ = **`SecretKeySpec(secretBytes, "HmacSHA256")`** (`zdo.java:24–49`).
- ✅ `beo` кэширует `Mac` по имени алгоритма (`beo.java`), `edo.invoke()` = `Mac.getInstance(name)` (`edo.java:16`).
- ✅ `y5d.P(String, Charset)`: если charset == `jo9.a` (UTF-8) → `zda0.q(str)` (= `str.getBytes(UTF-8)`),
  иначе через encoder (`y5d.java:510–514`, jadx-bad). Т.е. ключ Mac = байты секрета в UTF-8.
- ✅ `nn80.a` (jadx-bad): switch по `on80.a[jo0.ordinal()]`: 1–4→`kp50` (HmacSHA256), 5–8→`lp50` (HmacSHA384),
  9–12→`qp50` (HmacSHA512), 13→"Unsupported algorithm".

### 1.9 Прочее
- ✅ `x3f` реализует `DeviceIdRepository`: `getDeviceId()` кэширует значение в поле `d`,
  получая его корутиной `o62.N(j2h.a, f95)` (`x3f.java:138–146`).
- ✅ `igm` — класс HTTP-метода со строковым полем `a`; `chm.b` = `igm`; `chm.a` = `xld0` (URL).
- ✅ `amd0`: `http`/80 и `https`/443 — константы (`amd0.java`).
- ✅ Базовые хосты (контекст из более ранней работы, частично проверено): `https://5d.5ka.ru/api/` (каталог/магазины),
  `https://x5m.x5.ru/common/api/geo-adapter/public/v1` (гео); ID магазина = `sap_code`, передаётся как `store_id`
  и заголовок `X-USER-STORE`; скидки: `GET catalog/v3/discounts`; категории: `GET catalog/v3/stores/{id}/categories`.
- ✅ Методическое: бинарный grep по `.dex` ненадёжен — работать только по декompилированным исходникам.

---

## 2. Рабочие гипотезы (⚠️ не подтверждены полностью)

1. **X-SIGN — обычный JWT** `header.payload.signature` из трёх base64url-частей без паддинга.
   Основание: `f6o.toString()` + `nn80.a`. Не проверено на живом сервере (см. §6).
2. ~~Header JSON~~ → ✅ подтверждено: `{"alg":"HS256","typ":"JWT"}` (§1.7).
3. ~~`y5d.P`~~ → ✅ подтверждено: `secret.getBytes(UTF-8)` (§1.8).
4. ~~`kp50` = `HmacSHA256`~~ → ✅ подтверждено через `zdo`/`beo`/`edo` (§1.8).
5. **Сервер не учитывает query-параметры при проверке подписи** — следует из кода `xia.java`
   (`request_url` без query), но не проверено.
6. **Один секрет используется для всех хостов** (`5d.5ka.ru`, `x5m.x5.ru` и др.) — `msk` создаётся глобально;
   проверка по хостам не проводилась.
7. **Device ID** — стабильная строка из хранилища (`x3f` → SharedPreferences); формат (UUID/случайная строка) неизвестен.

---

## 3. нерешенные вопросы (❓ — зафиксировать и не гоняться)

1. ~~Точный состав header JSON~~ → ✅ закрыт (§1.7): `{"alg":"HS256","typ":"JWT"}`.
2. ~~Точное имя алгоритма Mac~~ → ✅ закрыт (§1.8): `HmacSHA256` через `zdo`→`SecretKeySpec("HmacSHA256")`.
3. ~~Реализация `y5d.P`~~ → ✅ закрыт (§1.8): `str.getBytes(UTF-8)` при UTF-8.
4. Точный вид `request_url` для конкретного эндпоинта (ведущий `/`, префикс `api/`, host:port) —
   заполнение `xld0.h` по эндпоинтам не прослежено.
5. Значение/формат device ID (цепочка `x3f → r3f/f95` не дочитана).
6. Источник `X-SESSION-ID` (`zs70.a` не читался).
7. Какая из двойных реализаций (`mie` vs `psk`) реально используется в рантайме.
8. Значение `Screen-density` (`fg1.a`) и детали интерфейса `rky`.
9. Живая проверка подписи (200/403) — не выполнена (по текущему заданию запросы к прод-API не отправлялись).

---

## 4. Отвергнутые гипотезы (❌)

1. ❌ «X-SIGN — просто HMAC от URL (hex/base64)» — отвергнуто: это трёхчастная JWT-строка (`f6o`, `nn80`).
2. ❌ «В payload есть `exp`/`iat`/иные claims» — отвергнуто: ровно 5 ключей (`kie` case 0).
3. ❌ «Base64 стандартный (с `=`-паддингом)» — отвергнуто: URL-safe без паддинга (`er3.a = zq3.h.d(ABSENT)`).
4. ❌ «`timestamp` в миллисекундах» — отвергнуто: Unix-секунды (`fhn.a`).
5. ❌ «`request_url` включает query-строку» — отвергнуто кодом: только `scheme://host+path` (`xia.java`, `yld0.d`).
6. ❌ «Бинарный grep по `.dex` достаточно точен» — отвергнуто методически: нужны декompилированные исходники.

---

## 5. Проанализированные файлы (ключевые)

| Файл (в `/…/sources/defpackage/`) | Роль |
|---|---|
| `tv.java` | инъекция заголовков (case 14; конструктор стр. 673) |
| `k7a.java`, `m52.java` | «HeadersInterceptor», wiring `G()` |
| `xia.java` | корутина на запрос: url/method/deviceId → `msk.a` → `tv` |
| `mie.java`, `psk`(osk) | реализации `msk` (подписант), общий секрет |
| `kie.java` (case 0), `efa.java`, `uso.java`, `svl.java` | построение payload (LinkedHashMap) |
| `dag0.java` (`J`, стр. 163) | `uso`/`efa` → `JsonObject` (порядок ключей) |
| `ve1.java` (`I`) | оркестрация: header + payload + Mac → `f6o` |
| `nn80.java` | base64(header/payload), Mac `doFinal`, `lgx` |
| `f6o.java` | результат; `toString()` = JWT-строка |
| `lgx.java`, `msd0.java` | пары (подпись, вход) и (header, payload) |
| `lvl.java`, `kvl.java` | `Header(alg, typ, kid)` и его сериализатор |
| `jo9.java`, `xjo.java` | кодировки (UTF-8), JsonPrimitive-хелперы |
| `bo70.java`, `nlo.java`, `im70.java`, `stb.java` | Json-конфиг подписи; интерфейс энкодера |
| `zq3.java`, `er3.java` | Base64: URL-safe, без паддинга |
| `zda0.java` | UTF-8 String ↔ bytes (`o`, `q`) |
| `uc1.java`, `xld0.java`, `yld0.java`, `igm.java`, `amd0.java` | модель URL и метода |
| `tky.java`, `oyn.java`, `fhn.java`, `ihn.java` | platform/versionName; time → секунды |
| `x3f.java`, `chm.java`, `hj80.java`, `ro.java`, `zl5.java` | device ID; holder запроса; конструкторы подписанта с секретом |

Дополнительно: `/home/longley/Projects/apk_test/pyaterochka-api.md` — существующий справочник эндпоинтов
(без X-SIGN); извлечённый APK — `124-pyaterochka-ru-4.6.0-Wildroid.ru/`.

---

## 6. Выбор магазина и store-режим (ценники в магазине) — приоритетная задача

### 6.1 Модель AppMode: store vs delivery ✅

- Домен: `pyaterochka/app/delivery/orders/appmode/domain/model/AppMode.java` (sealed-интерфейс).
  - `AppMode.Store(address, house, sapCode, updateTimeMs)` — `typeValue = "store"`.
  - `AppMode.Delivery(address, house, sapCode, name)` — `typeValue = "delivery"`.
  - Перечисление UI-типов: `AppModeTypeModel` (`orders/appmode/domain/model/`): `DELIVERY`, `STORE` (ordinal 1/2).
- Каталог видит свой срез: `catalog/dependency/order/domain/model/AppModeCatalog` (+ `STORE_TYPE = "store"`),
  мост `communicator/catalog/domain/mapper/AppModeMapper` (AppModeCatalog ↔ AppMode).
- Интерактор `communicator/catalog/domain/interactor/AppModeCatalogInteractorImpl`:
  `getAppMode` / `findAppModeStore` / `findAppModeDelivery` / `updateAppMode` → делегирует в
  `orders/appmode/domain/interactor/AppModeInteractorImpl` → `AppModeRepository`.

### 6.2 Хранение активного магазина ✅

- `AppModeRepository` (интерфейс) → `AppModeRepositoryImpl` (`orders/appmode/data/`):
  Room-таблица `app_mode` (`AppModeEntity`, `AppModeDao`/`AppModeDao_Impl`), транзакции через `DbTransactionRunner`.
  - Поля сущности включают `sapCode`, `address`, `house`, `type` (Store/Delivery), `lastUpdateTimeMs`.
  - `setAppModeAsActive` / `getActiveAppMode` / `updateAppMode` / `observeActiveAppMode`.
- `AppModeEntityKt.toDomain()` (line 72): Store → `new AppMode.Store(address, house, sapCode, lastUpdateTimeMs)`.
- Корневой источник sapCode для сети: `sdkdeliverycore/dependency/ActiveSapCodeRootUseCase` (интерфейс, `String invoke()`)
  → `communicator/root/domain/usecase/ActiveSapCodeRootUseCaseImpl` →
  `orders/apimodule/domain/ActiveSapCodeRepository` → `orders/base/data/ActiveSapCodeRepositoryImpl`
  (читает `AppModeDao`, возвращает sapCode активного режима).

### 6.3 Передача магазина в сеть ✅

- Заголовок `X-USER-STORE` добавляется в каталог-запросы delivery-SDK:
  `sdkdeliverycore/network/DeliveryRequestHeaders{,Kt}.java` + лямбда
  `DeliveryRequestHeaders$append$sapCode$1` (вызывает `ActiveSapCodeRootUseCase`).
  Тело `append` пропущено в jadx-full; читаемые fallback-интерцепторы с тем же заголовком:
  `defpackage/{c10,qi7,mlu,iyx,tuv,ud8}.java` (c10:166, qi7:65, mlu:162, iyx:50, tuv:36, ud8:127).
- Store-scoped каталог: sapCode подставляется **в path** как `stores/{sapCode}` (см. §6.5).
- Значение mode для каталога: `mode` param = `typeValue` AppModeCatalog ("store"/"delivery").

### 6.4 API выбора магазина (map-модуль) ✅

- `map/storemap/root/data/remote/StoresApi(.Impl)`: `getStoreInfo(sapCode)`, `getStoresInTheArea(bbox)`;
  тела пропущены (classes7.dex), но сигнатуры и DTO читаемы.
- Реальный HTTP-клиент магазинов: `hi80` (интерфейс) → `defpackage/ii80.java` (jadx-bad, `com.xfivetech.shops`):
  - `GET api/shops/v1/shops/find-closest?lat={lat}&lon={lon}` — ближайший магазин по координатам (автовыбор).
  - `GET api/shops/v1/shops/{sapCode}` (+ query `group=select` при необходимости) — карточка магазина.
  - `api/shops/v1/shops/sellers` — продавцы.
  - Базовый URL: `this.b.invoke(m0b0.TC5)` = `https://5d.5ka.ru/api/`.
- DTO магазина (`map/storemap/root/data/remote/model/StoreDto.java`, @SerializedName):
  `address`, `work_start_time`, `work_end_time`, `has_store_catalog`, `is_24h`, `lat`, `lon`, `metro`, `sap_code`.
  Ответ-обёртка: `StoresWrapperDto`.
- Выбор магазина в UI: `map/storemap/storelist/domain/SetActiveStoreUseCase` +
  `map/storemap/storedetails/domain/ChooseStoreUseCase`; сохранение в историю режимов:
  `map/dependency/domain/usecase/StoreAppModeInHistoryMapUseCaseImpl` → `AppModeInteractor.updateAppMode(AppMode.Store(...))`
  (маппер `communicator/map/domain/model/AppModeMapExtensionsKt`, `updateTimeMs = System.currentTimeMillis()`).
- Репозиторий карты `StoreRepositoryImpl` (`map/storemap/root/data/`): потоки `activeStoreFlow`, `locationsFlow`,
  `storesFlow`; `UserChangeAreaUseCase` — смена области карты.

### 6.5 Store-scoped эндпоинты каталога (store-режим) ✅

Из `defpackage` (jadx-bad) и dex-строк (`classes4/5.dex`), все под TC5-базой, path содержит sapCode:

| Эндпоинт | Источник | Назначение |
|---|---|---|
| `api/catalog/v3/stores/{id}/search` (+hdrs `x-user-segments`, `x-sellers`) | `dh60.java:497` | поиск товаров в магазине |
| `api/catalog/v3/stores/{id}/search-by-titles` | `dh60.java:1784` | поиск по названиям |
| `api/catalog/v2/stores/{id}/promotions` | `dh60.java:103` | **акции/скидки магазина** |
| `api/catalog/v3/stores/{id}/products` | `vuy.java:106` | товары магазина |
| `api/catalog/v2/stores/{id}/products/{ids}` | `yb8.java:101`, `hb8.java:102` | пачка продуктов |
| `api/catalog/v3/stores/{id}/stickers/{stickerId}/products` | `yb8.java:501` | товары стикера (ценника!) |
| `api/catalog/v3/stores/{id}/showcases/{key}?mode={mode}&include_restrict=true` | `d77.java:1026` | витрины |
| `catalog/v3/stores/{id}/partner-categories` | `xmx.java:77` | категории партнёров |
| `catalog/v2/stores/{id}/products/{pid}?mode={mode}&partner_store_id={sap}` | `ip0.java:76` | товар с режимом |

- Интерфейс `catalog/base/data/remote/CatalogDeliveryApi` (d2-дескриптор): `getCatalogCategories(storeId, mode, includeRestrict)`,
  `getCatalogCategoriesWithPartners(excludes, adContext, sellers)`, `getCategoryLevelTwoFull(categoryId, showPromo, partnerSapId, sellerType, ...)`, `getPromotions`, `getComboSets`.
- Прочие store-версии: `catalog/v4/stores/` (classes4.dex, маркеров в jadx не найдено — ⚠️ v4 существует в строках, детали не прочитаны).

### 6.6 Главный эндпоинт «все скидки магазина» — `promoanddiscount` ✅

Ключевой модуль: `catalog/promoanddiscount/` (картинка «Акции и скидки» магазина).

- API: `PromoAndDiscountProductsApi` (`catalog/promoanddiscount/data/remote/`):
  - `getPromoAndDiscountProducts(storeId, mode, excludes, orderBy, priceMin, priceMax, specialOffers, categories, brands, offset, limit, includeRestrict, screenDensity)` → `CatalogPromoAndDiscountProductsDto`
  - `getMarkdownDiscountProducts(storeId, mode, ?, priceMin, priceMax, ...)` — тот же DTO (только «уценка/скидка»).
  - Тела Impl пропущены во всех деревьях, но URL найдены в dex (`classes4.dex`):
    - `GET api/catalog/v3/listing` — все промо/скидки;
    - `GET api/catalog/v3/markdown` — только markdown-товары.
  - Имена query-параметров (подтверждены строками dex, snake_case):
    `store_id`, `mode`, `order_by`, `price_min`, `price_max`, `special_offers`, `categories`, `brands`, `excludes`, `offset`, `limit`, `include_restrict`.
  - Базовый URL — `DeliveryConfigRepository.getServerApiUrl()` (DI: `CatalogPromoAndDiscountProductsModuleKt`, jadx-out2:142) — т.е. НЕ `m0b0.invoke`, а конфиг-сервер (обычно `https://5d.5ka.ru/api/`).
- Ответ: `CatalogPromoAndDiscountProductsDto { categories: List<CatalogPromoAndDiscountCategoryDto> }`;
  категория: `{ id, name, productsCount, description, descriptionHtml, products: List<CatalogPreviewProductDto> }`.
  Т.е. **один запрос отдаёт все скидки магазина, сгруппированные по категориям, с ценами и `price_min/price_max` фильтрацией**.
- Сортировки «Акции и скидки» (`PromoAndDiscountSorts.getSorts()`):
  `DEFAULT_CATEGORY(category)`, `DISCOUNT(discount_desc)` ← сортировка по размеру скидки, `CHEAPER(price_asc)`,
  `MORE_EXPENSIVE(price_desc)`, `RATING(rating_desc)` (скрыта за feature-toggle).
  (enum `CatalogSort`: category, lot_desc, date_desc, price_asc, price_desc, discount_desc, rating_desc, popularity)
- Переключатель «Акции / Скидки» на экране: `parameters.isMarkdown()` → `getMarkdownDiscountProducts` (v3/markdown).

Уточнение к §6.5: `api/catalog/v2/stores/{id}/promotions` возвращает НЕ товары, а дерево промо-категорий
(`PromoCategoryDto { id, name, levelTwoCategories: List<CategoryDto> }`, `defpackage/{wy10,yy10,xy10}` + `ck8`) —
это оглавление экрана «Акции и скидки», а не список товаров со скидками.

**Живая поправка (31.12.2026, §8):** `v3/listing` в проде возвращает НЕ сгруппированные категории, а плоский
объект `{ name, advertisement_banners, ad_config, recommendation_request_id, products: [...] }`.
`categories` — это query-фильтр (список id категорий), а не структура ответа. Гипотеза DTO про
`List<CatalogPromoAndDiscountCategoryDto>` живьём не подтвердилась.

**Живое наблюдение о составе (31.12, вечер):** `type=discounts&order_by=discount_desc` отдаёт до 1000 позиций;
верх выдачи — не-продукты с раздутыми процентами промо («носки -60%», канцелярия), а продов с умеренными
скидками (мороженое, пельмени, овощи) в выдаче меньше, и они ниже по списку. Это НЕ баг интеграции
(проверено curl на магазине 36TL): таков состав промо 5ka.

### 6.7 Вывод для задачи «скидки в конкретном офлайн-магазине» ✅

Минимальный набор для внешнего клиента:
1. Выбрать магазин: `GET api/shops/v1/shops/find-closest?lat&lon` или список по bbox → нужен `sap_code`
   (в поле `has_store_catalog` проверять наличие каталога магазина).
2. Все скидки магазина одним запросом:
   `GET api/catalog/v3/listing?store_id={sapCode}&mode=store&order_by=discount_desc&offset=0&limit=100&include_restrict=true`
   (+ `price_min`/`price_max`, `categories`, `brands`, `special_offers` — фильтры).
   Ответ: категории → `products[]` (`CatalogPreviewProductDto` с `prices: ProductPriceDto`).
3. Для всех запросов — заголовки из §1.1 + X-SIGN (§1.2–1.8); `X-USER-STORE: {sapCode}` дублируется в SDK-запросах.

### 6.8 Открытые вопросы по store-режиму ❓

- ❓ Точные query-параметры пагинации/фильтров `v3/stores/{id}/search` (тело `dh60` частично восстановимо).
- ❓ `catalog/v4/stores/` — что добавляет (только строки в dex).
- ❓ Значение `special_offers` (формат списка) и допустимость `mode=store` vs отсутствие mode в `/listing`.
- ❓ Нужен ли X-SIGN для `api/shops/v1/*` (WAF 403 тест из pyaterochka-api.md §13 — проверить).
- ✅ Проверено: «все скидки одним запросом» = `api/catalog/v3/listing` (§6.6), а не v2/promotions.

---

## 8. Live-проверка: ServicePipe WAF и рабочие рецепты API (31.12.2026) ✅

Проверено реальными запросами с IP 94.41.234.72 (Ufanet, Уфа). Хост: `https://5d.5ka.ru/api/`.

### 8.1 WAF ServicePipe — рабочая формула обхода ✅

Для `5d.5ka.ru/api/*` достаточно:

1. **Cookies (тройка)**: `spid`, `spsc`, `spjser` (домен `.5ka.ru`). Генерируются эмуляцией challenge-страницы
   (`/tmp/opencode/sp_challenge2.js` → `/tmp/opencode/sp_cookies.txt`). Cookie `spjs` — «яд»: полный 4-cookie
   набор даёт стабильный 403 (повторно проверено 31.12: и на `/api/catalog/*` с Referer, и на `/api/shops/*`);
   любая пара/одиночная — 403; проходит только тройка.
2. **Полный browser User-Agent**: `Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36`.
   Сокращённый UA → 403 даже с валидными cookies.
3. **Заголовок `Referer`** (любое значение, работает даже `https://google.com/` или без схемы) — обязателен
   только для «обычных» путей `/api/catalog/*`. `Origin` НЕ заменяет Referer. Без Referer и без cookies → 403.

Дополнительно:
- **307 от WAF = ротация `spsc`** (не ошибка): `location` = тот же URL + `set-cookie: spsc=...`; повтор с новым
  `spsc` проходит. Клиент обязан обновлять jar и ретраить.
- **Обход для catalog без Referer**: процент-кодирование слэшей пути — `/api/catalog%2Fv3%2Flisting` проходит
  без Referer (правило WAF матчится по литеральному пути, `%2F` его не триггерит). Бэкенд декодирует корректно.
- Заголовки приложения **X-SIGN, X-DEVICE-ID, X-PLATFORM, X-APP-VERSION, X-PACKAGE-NAME, X-TENANT-ID,
  X-USER-STORE для `shops/*` и `catalog/*` НЕ обязательны** (валидный, невалидный и отсутствующий X-SIGN дают
  одинаковый результат). Это большое упрощение по сравнению с §6.7.
- 403-страница: «Проблемы со связью. Проверьте настройки интернета и VPN» + support ID.
- Бэкенд за WAF — Gravitee (`x-gravitee-transaction-id`, cookie `SRV`).
- ~~TLS-отпечаток не блокирует~~ **УТОЧНЁНО 31.12 (вечер): блокирует — см. §8.5.** Формула §8.1 достаточна
  только для «разрешённых» отпечатков (curl, python-urllib); OkHttp не проходит даже с валидной тройкой.
- Куки гео-адаптера `x5m.x5.ru` на `5d.5ka.ru` не действуют (пер-зона валидация).

### 8.2 Правила WAF по путям (замерщик, 31.12.2026) ✅

| Путь (обычный, с cookies+UA) | Результат |
|---|---|
| `/api/shops/*` | ✅ проходит (400/404/200 — от бэкенда) |
| `/api/catalog/*` | ❌ 403 без Referer; ✅ 200 с Referer |
| `/api/orders/*` | ⚠️ зацикленный 307 (рукопожатие ротации не завершается) |
| `/api/customer/*`, `/api/esia/*`, `/api/lego/*`, `/api/gatekeeper/*` | nginx 404 (на этом шлюзе не маршрутизируются) |
| `/api/carts/*` | `{"message":"Not Found"}` (приложение бэкенда) |
| `/api/catalog%2F...` (любой) | ✅ проходит без Referer |

❓ Почему literal-путь `/api/catalog/*` требует Referer, а `/api/shops/*` нет — механизм правила ServicePipe
не восстановлен (checkjs 460КБ с шифрованной таблицей строк). ❓ Приложение в коде Referer не выставляет —
вероятно, его добавляет ServicePipe SDK (`use_servicepipe_sdk` в `pd2.java`) или WebView-слой.

### 8.3 Рабочие эндпоинты и живые данные ✅

1. **Поиск ближайшего магазина**: `GET api/shops/v1/shops/find-closest?lat={lat}&lon={lon}` (только lat/lon).
   Ответ: `{"sap_code":"36TL","has_24h_delivery":false}`.
   - 15513 «Мы пока не доставляем по выбранному адресу» — для центр-Москвы (55.7558,37.6176) даже повторно;
     дляМосковской обл. (55.65,37.35) → `34AM`, Казань → `J856`, Екатеринбург → `J125`, Новосибирск → `G251`.
     ❓ Логика 15513 (зона доставки vs наличие магазина) не выяснена — для офлайн-скидок несущественно.
2. **Карточка магазина**: `GET api/shops/v1/shops/{sap_code}` → `{sap_code, tenant, city, region_id, address,
   lat, lon, work_start_time, work_end_time, delivery_cost, minimal_items_price, metro, ...}`.
   Проверено: `36TL` = Уфа, Пархоменко 123; `3925` = Екатеринбург, Фронтовых бригад 7.
3. **Все скидки магазина**: `GET api/catalog%2Fv3%2Flisting?store_id={sap_code}&mode=store&type=discounts&order_by=discount_desc`.
   - Ответ: `{name:"Акции и скидки", products:[≤1000]}` — плоский список. Полей пагинации нет; `limit/page_size/size`
     игнорируются (всегда 1000).
   - Цена: `prices.regular` (string), `prices.discount` (string, null если нет скидки).
   - `order_by=discount_desc` сортирует **по проценту скидки** (≈69.6%, 68.8%, 68.2%...), не по абсолютной
     сумме; допустимы и другие значения из `CatalogSort` (price_asc и т.д.).
   - `store_id` принимает и `sap_code` (`36TL`), и числовой id (`3925`).
4. **Дерево категорий магазина**: `GET api/catalog%2Fv3%2Fstores%2F{sap_code}%2Fcategories?mode=store`.
   Ответ: список `{id:"251C17045", name, type:"category_list", categories:[{id:"251C17046", name, image_link,
   gradient_start/end, ...}]}`. Формат id — `251C#####`.
5. **Скидки в категории**: `GET api/catalog%2Fv3%2Flisting?store_id={sap_code}&mode=store&type=category&category_id={id}&order_by=discount_desc`.
   Проверено: «Скидки недели» (251C17046) в Уфе → 625 товаров. Без `category_id` → 400 `category_id is required`;
   `category_id=1` → 404 «Категория не найдена».
6. `type` без значения / `mode` без значения → 422 (Field required). `catalog/v3/markdown`, `carousel-products`,
   `v2/filters` существуют в коде, живьём не тестировались.
7. Полные заголовки приложения + cookies + Referer каталог НЕ ломают (200).

### 8.4 Клиент

`/tmp/opencode/pya_client.py` — cookies + X-SIGN + авто-обработка 307-ротаций. Рабочий поток:
find-closest → sap_code → listing (скидки) → categories (дерево) → listing (категория).

### 8.5 WAF фильтрует отпечаток клиента, а не только cookies ✅ (31.12, вечер)

Обнаружено при интеграции в SaleScope (OkHttp). Матрица «свежая тройка cookie + browser UA + Referer»:

| Клиент | Протокол | Результат |
|---|---|---|
| curl (хост) | h2 | ✅ 200 `{"sap_code":"36TL"...}` |
| python urllib (хост) | h1 | ✅ 200 |
| Node + curl-бэкенд (sp_challenge.js) | h2 | ✅ сходится челлендж |
| OkHttp JVM (JSSE) | h1, h2 | ❌ 403 (даже с той же тройкой, что принята curl) |
| **OkHttp Android (Conscrypt), эмулятор** | h1, h2 | ❌ 403 (проверено на AVD android-30, cookies свежие, curl'ом те же в этот же момент — 200) |
| OkHttp + все app-заголовки (X-SIGN и др.) | h2 | ❌ 403 |
| WebView 83 эмулятора (challenge-путь) | h2 | ❌ челлендж не сходится (см. ниже) |
| headless Chrome 14x (хост) | h2 | ❌ жёсткий 403 даже на главной, без challenge-скриптов |

Выводы:
- ✅ **Куки не привязаны к отпечатку** (тройкуcurl'а принимают curl и python — разные отпечатки), но
  **WAF отдельным слоем проверяет отпечаток клиента** (TLS/HTTP-профиль) и OkHttp в него не попадает.
  Итог: «формула §8.1» — necessary, но не sufficient для OkHttp.
- ✅ `spjs` — яд, и это проверяется и на OkHttp: `PyaterochkaCookieJar.seed()` теперь фильтрует до тройки
  (раньше скармливал все 4 cookie → гарантированный 403, это маскировало/потрошено сегодня).
- ❌ **WebView-челлендж на эмуляторе не сходится**: checkjs'ы ставит только `spid` (это Set-Cookie сервера),
  `spsc` пустой, `spjser`/`spjs` не пишутся; сервер отклоняет proof → релоад-петля 30+ раз; JS-ошибок нет
  (hook'и console.error/onerror/unhandledrejection пусты); привязанный WebView (Activity) — то же;
  modern-JS API в checkjs отсутствуют (bundle компилируется под старые браузеры). Вероятно WebView 83
  (2020, x86-эмулятор) не проходит серверную валидацию proof. На реальном телефоне (WebView 100+) — ❓.
- ❌ headless Chrome на хосте получает 403 **на главной** (без скриптов челленджа) — «продвинутый» бот-детект
  или свой список отпечатков; curl/python при этом проходят.
- ✅ **РЕШЕНИЕ: WebView-транспорт — РАБОТАЕТ на Pixel 8 Pro** (итог 31.12, ~14:00): запросы к 5d.5ka.ru
  ходят через `fetch()` скрытого WebView (`PyaterochkaWebViewTransport`), челлендж решается его же JS.
  Полный сценарий (find-closest → магазин → 1000 скидок → 20 категорий → детали товара) — **7/7 проходов
  подряд** (~25–30 с, из них ~10–20 с на первичную решку челленджа).
  Нюансы, найденные прогонами:
  1. `spjs` в WebView-пути НЕ яд: сервер сам его ужимает (2455→133 байт) и принимает запрос с `{spid, spsc, spjs}`;
     яд `spjs` — только для OkHttp-пути с curl-куками.
  2. Правило Referer для literal `/api/catalog/*` за вечер стало строже (curl с любым Referer → 403),
     поэтому транспорт перекраивает путь в `%2F`-кодировку (`catalog%2Fv3%2Flisting`) — работает для всех путей.
  3. Детали товара (`catalog/v2/.../products/{plu}`) отдают `prices` как МАССИВ
     `[{value, placement_type}]` (promotional_primary/regular_secondary), а не объект →
     `PriceDtoSerializer` нормализует обе формы.
  4. Протухшие куки → сервер отдаёт жёсткий 403 БЕЗ challenge-скриптов → челлендж застревает.
     Транспорт детектит (403 + нет `script[src*=checkjs]`), вычищает ВСЕ куки 5ka (включая `SRV` —
     аффинити балансировщика Gravitee; «плохая нода» иначе держится вечно) и начинает заново.
  5. Частота fetch-опросов во время решки важна: 1/сек = спам-шторм, WAF не даёт сойтись (42–51 проба →
     timeout); 3 сек + сброс куков = стабильная сходимость за 2–4 пробы.
- ❓ Механизм отпечатка (только TLS? TLS+порядок заголовков? h2 SETTINGS?) не восстановлен.

### 8.6 Выбор города в пикере: geo-адаптер и bbox-магазины (31.12, ночь) ✅

Задача: у «Пятёрочки» в пикере не было поиска города (только «Найти рядом» — один ближайший магазин).
Сделано: поиск города текстом + список магазинов в ограничивающем прямоугольнике (как у Магнита).

- ✅ **Гео-адаптер X5** `https://x5m.x5.ru/common/api/geo-adapter/public/v1` (совместим с Яндекс.Геокодером):
  - `GET /geocode?geocode={запрос}&format=json&results=N&lang=ru_RU` — текстовый поиск, частичные запросы
    работают («Казан» → «г Казань» первым). В ответе `featureMember[].GeoObject`: `name`, `Point.pos` =
    **«lon lat»** (порядок обратный!), `metaDataProperty.GeocoderMetaData.kind` (locality/district/
    province/area/street), `Address.Components[{kind,name}]` — регион берём из `province`.
    ⚠️ Лишний уровень вложенности `metaDataProperty → GeocoderMetaData → {…}` (первой версии DTO его
    не хватало — kind/address молча оставались null).
  - `GET /suggest?q=…&types=locality` — автокомплит: чистые `name`+`subtitle` (регион), но **без координат** →
    для id города не годится (stores() нужен центр для bbox). Отклонён в пользу geocode.
  - Составной формат «Республика Татарстан (Татарстан), Казань» (search_text из suggest) — ❌ geocode не
    понимает: воспринимает строку целиком как текст и возвращает «улица Татарстан». Передаём сырой запрос.
  - Бокс bbox приложения `bbox=19.638 41.185~-168.997 81.856&rspn=1` — фильтр по РФ-окну (пересекающий
    антимеридиан, как зашито в приложении X5); с ним «Казань» по-прежнему первая.
- ✅ **WAF x5m** — тот же ServicePipe, но **без JS-челленджа**: без куки отдаёт `307` + `Set-Cookie:
  spid/spsc` (SameSite=None; Secure) + `Access-Control-Allow-Origin` (отражает Origin, allow-credentials).
  `fetch` в WebView разворачивает это сам. CORS пускает `https://5d.5ka.ru`.
  ⚠️ Два обязательных условия в WebView-транспорте: `credentials:'include'` в fetch (дефолтный
  same-origin не шлёт куки x5m cross-origin) и `CookieManager.setAcceptThirdPartyCookies(view, true)`
  (иначе куки x5m молча выбрасываются и 307-гейт зацикливается).
- ✅ **bbox-список магазинов** `GET 5d.5ka.ru/api/shops/v1/shops/?top_latitude&bottom_latitude&left_longitude&right_longitude`
  → `{"shops":[…]}`. Рамка Оренбурга (~8×8 км) → 84 магазина; рамка масштаба Москвы → упирается ровно в
  **500** (потолок ⚠️, порядок выдачи неизвестен). ShopDto: `lat`/`lon` — **строки** («54.742448700000000»),
  `city` — null, `address` в порядке компонентов геокодера («Башкортостан Респ, Уфа г, Пархоменко ул,
  Дом 133/2» — провайдер сворачивает в «Респ. Башкортостан, г. Уфа, ул. Пархоменко, д. 133/2»),
  `state` («active»), `type` («shop»), `has_store_catalog`.
  find-closest + карточка магазина из приложения убраны: bbox даёт всё за один запрос.
- ✅ **Провайдер**: `citySearch=true, storeSearch=true, nearbySearch=true`. `cities()` = geocode(term),
  kind ∈ locality/district, дедуп по id; **City.id = «lon,lat»** — координаты центра как самодостаточный
  id (переживают перезапуск: Store.cityId восстанавливается, openPicker строит City(id, "")). `stores()`:
  центр = город (из id) или геопозиция; рамка город ±0.1° (~11 км) / рядом ±0.03° (~3 км), округление
  до 5 знаков; отсеиваем магазины без каталога и не-active; поиск по строке — клиентская фильтрация
  по адресу (эндпоинта поиска магазинов по имени у X5 нет).
- ✅ **Самооздоровление куки** (ответ на вопрос «а автообновление есть?»): протухшие куки → жёсткий
  403 «Проблемы со связью» → транспорт вычищает куки **хоста упавшего запроса** (обобщено: и .5ka.ru,
  и x5.ru) и либо перешолливает челлендж 5d, либо просто повторяет запрос (307-гейт x5m перевыдаст куки).
  Проактивного обновления нет и не нужно: протухание всегда ловится 403, повтор прозрачен для вызывающей стороны.
- ✅ **WAF забанил домашний IP** (31.12, вечер): симптом — не 403, а «чёрная дыра»: `5d.5ka.ru` молча дропает
  SYN (curl `000` с таймаутом, poll'ы транспорта `code=null`, ICMP-пинг не проходит), при этом x5m (другая нода,
  91.206.100.43) с того же дома отвечает, VPS (другой IP) получает от 5d быстрый 403, мобильный интернет работает.
  Вывод: бан per-IP на 5d-ноде/балансировщике (спусковой крючок — день активной разработки с curl-петлями и
  перешолливанием челленджа, ❓ не выявлен); срок бана сервер не объявляет. В транспорт добавлен fail-fast:
  4 подряд `null`-poll'а (~30 c) → ошибка «webview fetch failed» вместо ожидания полного SOLVE_TIMEOUT (75 c).
- ❓ Жёсткий 403 от x5m (протухшие куки на «плохой ноде») в живых проверках не случался; сценарий
  транспорта его обрабатывает, но отдаёт ли x5m challenge-скрипт как 5d — не проверялось.
- ❓ Потолок 500 в bbox: для Москвы список — произвольная подвыборка. Для v1 принимаем как есть
  (❓ если пользователь пожалуется).

---

## 7. Текущая точка остановки

Завершено: цепочка X-SIGN (§1), выбор магазина и store-режим (§6), «все скидки одним запросом» = `v3/listing` (§6.6),
**live-верификация WAF и всех ключевых эндпоинтов (§8)**, Kotlin-интеграция в SaleScope и **открытие §8.5:
WAF фильтрует отпечаток клиента (OkHttp отвергается всегда)**.

**ИТОГ 31.12: «Пятёрочка» работает в приложении без прокси** — запросы ходят через WebView-транспорт
(`PyaterochkaWebViewTransport`), на Pixel 8 Pro полный сценарий проходит 7/7 раз. Юнит-тесты (MockWebServer)
зелёные; OkHttp-WAF-слой оставлен для тестов и как документированный рецепт §8.1.
Пикер расширен поиском города и bbox-списком магазинов (§8.6): `citySearch/storeSearch/nearbySearch`,
City.id = координаты центра, каталог — без изменений.

Осталось:
1. Пользовательский документ (.md, на русском) по сценарию: выбор магазина → все скидки магазина
   (сортировка по размеру скидки) → категория → скидки в категории. Без упоминания реверс-инжиниринга.
2. ❓ Низкий приоритет: механизм Referer-правила WAF, 307-петля на `/api/orders/*`, логика ошибки 15513,
   пагинация listing (лимит 1000 — потолок?), механизм отпечатка из §8.5, поведение решки на очень старых
   WebView — ✅ закрыто 31.12 вечером: эмулятор android-30/WebView 83 челлендж действительно не сходит,
   а на SaleScopeNew (API 36, WebView 133, KVM) PyaterochkaDeviceTest проходит за 10.8 с — проблема была
   только в старом WebView; на реальных телефонах и свежих эмуляторах всё ок.
