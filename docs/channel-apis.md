# API корпоративного клієнта для різних каналів

Статус: REST-контролери реалізовані всередині Corporate. Веб, мобільний застосунок і менеджер мають окремі маршрути; інші сервіси використовують gRPC. Зовнішні Auth та permission-сервіси підключаються за конфігурацією; без них бізнесові REST-операції недоступні.

Corporate залишається єдиним власником картки корпоративного клієнта й правил її зміни. Кожен канал має свій версійований контракт. REST-контролери викликають прикладні порти `application.port`; спільні читання й зміни виконують `RegistryQueries` та `RegistryCommands` у тому самому процесі. Додаткового мережевого виклику до самого себе немає. Звернення до Auth і сервісів прав виконуються через gRPC.

## Вебклієнт

Базовий маршрут: `/api/web/v1/corporate/current`.

| Метод і шлях | Відповідь |
| --- | --- |
| GET / | Картка компанії поточного профілю |
| GET /summary | Назви, тип клієнта, стан, резидентність, метадані логотипу |
| GET /contacts | Контакти організації та адреси |
| GET /registration | Реєстраційні та податкові реквізити |
| GET /economic-activities | Основний і додаткові види економічної діяльності |
| GET /logo | Зображення логотипу компанії; 404 `NOT_FOUND`, якщо логотипу немає |
| GET /presentation | Дані, які компанія редагує сама: phone, website, description, logo та revision для наступної зміни |
| PUT /presentation | Заміна phone, website, description; дозвіл на кожне змінене поле |
| PUT /logo?expectedRevision=N | Завантаження або заміна логотипу; CORPORATE_LOGO_UPDATE |
| DELETE /logo?expectedRevision=N | Видалення логотипу; CORPORATE_LOGO_UPDATE |
| GET /permissions | Таблиця дозволів поточного користувача за каталогом Corporate |

Клієнт не передає довільний clientId. Компанія визначається з перевіреного контексту обраного профілю. Перед читанням БД ClientCorporateQueries окремо викликає ResolveProfileAccess для активного членства і CheckProfilePermission для дозволу CORPORATE_DETAILS_READ. Перевіряється збіг усіх userId/profileId/legalEntityId у відповіді членства з перевіреним контекстом і цільовою компанією. Позитивного кешу членства немає. Перемикання профілю належить Auth і сервісу доступу.

Публічна картка не містить bankReference, bankTypeCode, внутрішніх UUID та технічного аудиту. Для отримання окремих частин картки використовуються явні ресурси; довільний перелік полів не надає доступу до внутрішніх атрибутів.

## Мобільний застосунок

Базовий маршрут: `/api/mobile/v1/corporate/current`. Доступні ті самі ресурси, включно зі змінами самообслуговування; summary є компактною відповіддю для головного екрана. Мобільний контракт має незалежну версію й може еволюціонувати з урахуванням старих версій застосунку. Джерело даних і перевірки доступу спільні з вебканалом.

## Менеджер банку

Базовий маршрут: `/api/bank/v1/corporate/clients`.

| Метод і шлях | Операція |
| --- | --- |
| GET / | Загальний перелік тільки з окремим дозволом CORPORATE_CLIENT_LIST_ALL, фільтри й пагінація |
| GET /{clientRef} | Банківська картка клієнта |
| PUT /{clientRef}/details | Повна заміна дозволених реквізитів |
| PUT /{clientRef}/state | Зміна стану картки |
| GET /{clientRef}/logo | Зображення логотипу клієнта |
| PUT /{clientRef}/logo?expectedRevision=N | Завантаження або заміна логотипу |
| DELETE /{clientRef}/logo?expectedRevision=N | Видалення логотипу |

Менеджер автентифікується окремим банківським Auth. Клієнтський токен не приймається цим API. `@PreAuthorize("@bankAuthorization.isAdmin(authentication)")` на банківському контролері вимагає адміністративне повноваження CORPORATE_BANK_ADMIN від банківського policy service. Заголовки або клієнтські ролі не можуть надати його. Додатково перевіряються дозволи CORPORATE_CLIENT_READ, CORPORATE_DETAILS_UPDATE та CORPORATE_STATE_CHANGE і область доступу працівника. Сам факт ролі «менеджер» не означає доступ до всіх клієнтів.

Записи вимагають Idempotency-Key та expectedRevision. PUT details є повною заміною редагованих реквізитів: відсутнє optional-поле очищається. Тип клієнта, основний ідентифікатор і банківська прив'язка не редагуються цим API. Створення клієнта залишається операцією банківського onboarding через gRPC, доки окремо не визначено повноваження менеджера на створення.

clientRef є непрозорим зовнішнім посиланням. Його декодування не замінює перевірку прав. Дані банківського працівника для аудиту отримуються з перевіреного контексту; поля actorId із тіла запиту не є довіреними.

## Інші сервіси

Використовують CorporateClientService через gRPC з mTLS та workload allowlist. У контракті застосовуються внутрішні clientId. Бізнесові правила, транзакції, revision та ідемпотентність виконуються у Corporate, незалежно від каналу.

## Перед підключенням HTTP каналів

- Клієнтський Auth уже має AccessContextService.ResolveAccessContext для перевірки токена й отримання внутрішніх userId/profileId/legalEntityId. Очікувана audience задається конфігурацією сервера.
- Членства й профільні права реалізовано в obs-corporate-access-service. Поточний Corporate використовує legacy-контракт obs.corporate.v1; Access обслуговує його сумісним адаптером із тими самими перевірками, що canonical obs.access.v1.
- Банківський адаптер очікує окремий Auth endpoint із wire-контрактом AccessContextService.ResolveAccessContext та audience obs-bank-corporate-api. Це вимога до майбутнього банківського Auth; його реалізація не додана в цьому репозиторії. Банківський permission endpoint перевіряє працівника та target legalEntityId. Операція переліку вимагає явного глобального дозволу; перелік лише призначених менеджеру клієнтів ще не реалізований.
- REST-зміни записують у caller аудиту `http:bank:<verified-userId>` з банківського Auth. gRPC-зміни продовжують записувати workload. Передачу людського actor через зовнішній gRPC-контракт потрібно визначити окремо.
- Недоступність Auth або перевірки дозволів не дозволяє виконати бізнесову операцію. Помилки авторизації не розкривають наявність чужої компанії.

HTTP відповіді з реквізитами мають Cache-Control: no-store. REST приймає лише Authorization: Bearer; cookie-сесії та Basic Auth не використовуються. CORS не відкритий: фронтенд слід проксувати через той самий origin або окремо налаштувати дозволені origins. HTTPS завершується на довіреному ingress/gateway; порт 8080 не слід публікувати напряму в інтернет. Токени й персональні реквізити не додаються до логів та tracing attributes.


## Конфігурація інтеграції

| Змінна | Призначення |
| --- | --- |
| CORPORATE_HTTP_CLIENT_AUTH | gRPC target клієнтського Auth, наприклад dns:///obs-auth-service:9090 |
| CORPORATE_HTTP_CLIENT_PERMISSIONS | gRPC target Access, наприклад dns:///obs-corporate-access-service:9094 |
| CORPORATE_HTTP_BANK_AUTH | Окремий gRPC target банківського Auth |
| CORPORATE_HTTP_BANK_PERMISSIONS | gRPC target банківських прав |
| CORPORATE_HTTP_TLS_CERTIFICATE | PEM клієнтського сертифіката Corporate для вихідного mTLS |
| CORPORATE_HTTP_TLS_PRIVATE_KEY | PEM приватного ключа вихідного клієнта |
| CORPORATE_HTTP_TLS_CA | PEM довіреного CA залежностей |
| CORPORATE_HTTP_REFERENCE_KEY | Base64 випадкових 32 байтів для clientRef; окремо від cursor-key, спільний для реплік |

Кожна пара Auth + permissions налаштовується разом. Якщо пара відсутня, відповідний канал повертає 503 після отримання Bearer-токена; без токена — 401. Помилкові або неповні TLS-налаштування зупиняють запуск. Plaintext fallback немає. Кожен gRPC-виклик має deadline 1500 ms. Сервіси залежностей повинні дозволяти workload Corporate на цих методах.

Auth consumer snapshot знаходиться в src/main/proto/obs/auth/v1/access_context.proto. Він містить тільки потрібний wire-контракт клієнтського Auth, з ізольованим Java package. Перевірка дозволів використовує legacy CheckProfilePermission через сумісний адаптер Access. Окремий artifact obs-corporate-access-api вже доступний для переходу Corporate на canonical контракт; Auth переведено на нього. Налаштування адрес і взаємних workload allowlists наведено в [інструкції Access](../../obs-corporate-access-service/docs/integration.md).

Для клієнта: featureCode=CORPORATE_DETAILS_READ, action=READ, userId/profileId/legalEntityId з Auth. Для банку: userId з банківського Auth, legalEntityId з декодованого clientRef, featureCode залежить від маршруту. Для глобального переліку: featureCode=CORPORATE_CLIENT_LIST_ALL, action=READ, resourceType=CORPORATE_REGISTRY, resourceId=corporate, legalEntityId порожній. Банківський policy adapter має явно підтримати цей контракт і відмовляти за замовчуванням.

clientRef шифрується окремим ключем AES-256-GCM або AES-256-GCM-SIV. Повторне представлення того самого клієнта може мати інший clientRef, який декодується в той самий ID; клієнт не повинен порівнювати ці рядки як стабільні ідентифікатори. Під час [ротації](crypto.md) збережіть ключі читання старих посилань. Ідемпотентна мутація повертає початкові бізнесові дані та revision, але clientRef при формуванні відповіді може змінитися.

## Приклад редагування

PUT /api/bank/v1/corporate/clients/{clientRef}/details

```json
{
  "expectedRevision": 1,
  "details": {
    "legalName": "ТОВ Приклад",
    "shortName": "Приклад",
    "resident": true,
    "email": "office@example.test",
    "phone": "+380441234567",
    "primaryActivity": {"code": "62.01", "name": "Програмування"},
    "additionalActivities": []
  }
}
```

Потрібні заголовки Authorization: Bearer та Idempotency-Key. Приклад повністю замінює редаговані реквізити, зокрема очищає не передані адреси, реєстрацію й податковий блок. Для редагування форми необхідно спочатку прочитати поточну картку та передати всі потрібні редаговані поля. Невідомі поля (зокрема kind, identifier, bankReference, actorId) у запиті відхиляються.

PUT /api/bank/v1/corporate/clients/{clientRef}/state приймає `{"expectedRevision": 2, "state": "ACTIVE"}` з тими самими заголовками. Конфлікт версії або ключа — 409; невалідні дані — 400; відсутня автентифікація — 401; заборона прав — 403; дозволена до пошуку, але відсутня картка — 404; недоступність залежності — 503. Тіло помилки: `{"code":"STALE_REVISION"}`. Успішні операції повертають 200.

Перелік приймає pageSize (0 означає 50, максимум 100), pageToken, kind і state. Сторінковий курсор прив'язаний до банківського працівника й фільтрів; право глобального перегляду перевіряється на кожному запиті.


## Самообслуговування компанії

Користувачі компанії змінюють лише некритичні дані: логотип, контактний телефон, веб-сайт і опис. Кожне поле має окремий дозвіл; каталог, таблиця дозволів і що потрібно в Access описані в [permissions.md](permissions.md). Реквізити, ідентифікатори, адреси, email організації та стан картки змінює тільки банк.

```http
PUT /api/web/v1/corporate/current/presentation
Authorization: Bearer <token>
Idempotency-Key: <key>
Content-Type: application/json

{"expectedRevision": 3, "phone": "+380441234567", "website": "https://example.test", "description": "Виробник меблів"}
```

Це повна заміна трьох полів: відсутнє або порожнє значення очищає поле. Зайві пробіли на краях відкидаються. `website` — абсолютна адреса http/https до 255 символів без облікових даних, допускається кириличний домен. `description` — до 2000 символів, переноси рядків зберігаються. Дозвіл потрібен лише для поля, що змінюється. Відповідь і GET `/presentation` повертають поточні значення та `revision`; публічна картка revision не показує. Конфлікт версії — 409, бракує дозволу — 403, невалідні дані — 400. Повтор з тим самим ключем повертає першу відповідь. Аудит записує користувача компанії з profileId; відмови до сценарію теж аудитуються з каналом WEB або MOBILE.

Телефон зберігається в реквізитах картки, тому його змінює й банк повною заміною реквізитів (PUT details, ReplaceClientDetails). Веб-сайт, опис і логотип банківська заміна реквізитів не змінює. Конкурентні зміни компанії й банку розділяє revision. У вебі й мобільному застосунку `website` показується в contacts, а `description` — у summary. Банківська картка містить `presentation` з website і description.

## Логотип клієнта

Логотип призначений для показу компанії в UI. Приймаються PNG, JPEG і WebP розміром до 512 KiB (524288 байтів). Content-Type має збігатися із сигнатурою файлу; SVG та інші формати відхиляються. Тіло PUT — сирі байти зображення, не multipart:

```bash
curl -X PUT "https://<gateway>/api/bank/v1/corporate/clients/{clientRef}/logo?expectedRevision=3" \
  -H "Authorization: Bearer <token>" -H "Idempotency-Key: <key>" \
  -H "Content-Type: image/png" --data-binary @logo.png
```

Відповідь PUT і DELETE — банківська картка з новою revision та полем `logo` (`mediaType`, `size`, `digest`) або `null`. Зміна логотипу потребує дозволу CORPORATE_DETAILS_UPDATE, читання — CORPORATE_CLIENT_READ. Заміна й видалення логотипу закритої картки — 409 `INVALID_TRANSITION`. Видалення відсутнього логотипу не змінює revision. Повтор з тим самим Idempotency-Key повертає початкову відповідь. Невідповідний формат, розмір або відсутній expectedRevision — 400; Content-Type не `image/*` — 415.

У вебі й мобільному застосунку `summary.logo` (та `summary` у повній картці) містить ті самі метадані або `null`. Зображення отримується через GET /logo з тим самим Bearer-токеном, тому `<img src>` напряму не працює: UI завантажує зображення через fetch і показує його як blob URL. Відповідь має точний Content-Type, `ETag` дорівнює `digest`, `Cache-Control: no-store` і `X-Content-Type-Options: nosniff`. Зміна `digest` означає нове зображення. Користувач компанії з дозволом CORPORATE_LOGO_UPDATE змінює логотип через PUT/DELETE `/current/logo` з тими самими правилами формату.

## Делеговані користувацькі gRPC-запити

Сервіс-викликач передає в ReadClientForUser внутрішній clientId і клієнтський accessToken. Corporate сам перевіряє токен у Auth, визначає userId/profileId/companyId та виконує ті самі перевірки членства й дозволу, що й REST. userId з metadata або тіла запиту не приймається. Токен не можна записувати в журнали або tracing attributes.

Workload сервісу має входити тільки в CORPORATE_DELEGATED_READERS. Така ідентичність не може викликати ReadClient, BrowseClients, LocateBankClient або системні мутації; перетин із CORPORATE_READERS/CORPORATE_WRITERS зупиняє запуск. Для системних інтеграцій і користувацького трафіку використовуйте різні workload identities/сертифікати. Не додавайте користувацькі сервіси в привілейовані списки як обхід перевірки токена.

Відповідь gRPC є внутрішнім контрактом. Зовнішній сервіс повинен сформувати свій клієнтський DTO, не пересилати всі внутрішні поля або UUID безпосередньо в UI.

## Контракт членства та адміністратора

ResolveProfileAccess викликається з userId/profileId з Auth. Його allowed=true має означати актуальний активний зв'язок користувача з компанією та профілем, включно зі строками чинності. Власник членства повинен перевіряти актуальні дані без застарілого позитивного кешу й повертати userId, profileId, legalEntityId. Corporate відхиляє незбіг будь-якого з цих значень. Недоступність перевірки — 503 у REST / UNAVAILABLE у gRPC; відсутній зв'язок — 403 / PERMISSION_DENIED.

Кожен новий запит виконує нову перевірку. Це не скасовує вже авторизований запит, що виконується одночасно з відкликанням членства: атомарного розподіленого блокування між сервісом членства та Corporate немає.

BankAuthorization перевіряє адміністратора через банківський CheckProfilePermission: featureCode=CORPORATE_BANK_ADMIN, action=ACCESS, resourceType=CORPORATE_REGISTRY, resourceId=corporate. Це додаткова обов'язкова перевірка перед дозволом на конкретну операцію, а не автоматичний доступ до всіх клієнтів. Банківський сервіс прав має реалізувати це повноваження. Членство працівника банку в компанії-клієнті не вимагається.

Сервіс членства — obs-corporate-access-service, окремий власник корпоративних профілів і клієнтських дозволів. Банківські Auth/policy провайдери потребують окремої реалізації. Інтеграційні тести Corporate запускають контрольовані gRPC-сервери залежностей; підключення реальних сервісів вимагає адрес, mTLS та workload allowlists.
