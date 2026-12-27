# SOLID у Corporate

Рефакторинг зберігає DDD-модель `Client` і відділяє прикладні сценарії від конкретних адаптерів. REST, gRPC і Kafka викликають контракти з `application.port`; Spring зв'язує їх із реалізаціями в `application.service`.

## Що змінилося

| Принцип | Реалізація | Як перевірити |
| --- | --- | --- |
| **S — Single Responsibility** | `RegistryCommands` виконує атомарні зміни; `RegistryQueries` читає картки й сторінки; `IdempotentClientMutations` керує квитанціями та replay. `JpaClientRepository` працює з агрегатом і його зв'язками, `JpaClientLogoRepository` — із байтами логотипу. JSON-кодування та шифрування реалізовано в окремих адаптерах. | Тести ідемпотентності, логотипів і чинні інтеграційні сценарії. |
| **O — Open/Closed** | Сценарії приймають порти через конструктор: нова реалізація сховища, Auth, кодування чи курсорів підключається без зміни бізнесового алгоритму. Аудит визначається `@AuditedClientMutation`, а не назвами сервісів і методів. | `IdempotentClientMutationsTest` використовує альтернативні receipt/snapshot адаптери; `CorporateAuditBoundaryTest` перевіряє довільну назву позначеної мутації. |
| **L — Liskov Substitution** | Реалізація порту повинна зберігати його результати, відмови й транзакційні гарантії: replay повертає початкову картку; змінений payload конфліктує; недоступний Auth/policy не дозволяє дію; відсутнє зображення не повертає сторонні байти. `RecordedMutation` захищає масиви від зміни через зовнішні посилання. | `IdempotentClientMutationsTest`, `RecordedMutationTest`, `GrpcChannelAccessTest`, `BankAuthorizationTest`, `JpaClientLogoRepositoryTest`. |
| **I — Interface Segregation** | Доступ розділено на `AccessAuthentication`, `ClientMembership`, `PermissionAccess`; збереження — на `ClientReader`, `ClientLocking`, `ClientWriter`, `ClientLogoReader`, `ClientLogoWriter`. Вхідні порти відокремлюють registration, lookup, state/details/logo/presentation updates та сценарії каналів. | Конструктори споживачів містять лише потрібні можливості; контролери, gRPC і Kafka залежать від `application.port`. |
| **D — Dependency Inversion** | Сценарії залежать від власних контрактів і доменних типів. Jackson реалізує `MutationFingerprintCodec` у `infrastructure.serialization`. Адаптери `ClientReferences` і `PageCursors` використовують `AeadKeyRing` у `infrastructure.security`. JPA та gRPC реалізують відповідні порти збереження й доступу. | `ArchitectureRulesTest` перевіряє напрям залежностей; регресійні тести перевіряють сумісність із попередніми форматами. |

## Контракти та заміна реалізацій

Порт визначає поведінку, а не лише сигнатуру. Новий адаптер має підтримувати ці умови:

- `ClientReader` повертає агрегати без завантаження байтів логотипу; сторінки впорядковані за часом створення та ID і починаються строго після заданої позиції. `ClientLookup.read` повідомляє `NOT_FOUND`, якщо картки немає; `ClientLogoQueries.logo` — якщо немає логотипу.
- `ClientLocking.findForUpdate` тримає блокування до завершення транзакції викликача. `ClientWriter` і `ClientLogoWriter` виконують запис у цій транзакції та flush, щоб порушення constraints і revision виникали під час операції. `ClientWriter` залишає призначення ID і просування revision сховищу.
- `ClientLogoReader` читає зображення лише для наявного клієнта з метаданими логотипу. Відсутня картка, метадані чи байти означають відсутність логотипу.
- `ClientMutations` виконується в транзакції сценарію. `MutationReceipts` блокує ключ перед читанням/записом; namespace залишається `caller + ClientChange.name() + key`. Replay з однаковим SHA-256 повертає початкову відповідь без повторного виконання дії; інший payload дає `IDEMPOTENCY_CONFLICT`.
- `ClientSnapshotCodec` має читати вже збережені protobuf-відповіді. `MutationFingerprintCodec` має зберігати попередні байти JSON-конверта з `clientId` та `body`, включно з `null`, інакше чинні REST-квитанції будуть конфліктувати.
- `AccessAuthentication` зберігає розділення CLIENT/BANK і відмови для невалідного токена; `ClientMembership` та `PermissionAccess` отримують свіжі рішення. Недоступність залежності залишається помилкою, а не дозволом. `allows` відрізняється від `require` лише поверненням `false` замість відмови для забороненої дії.
- `ClientReferences` читає формат `c1_`, видає версіоновані `c2_` та зберігає криптографічний контекст і валідацію UUIDv7. Декодування посилання не надає дозволу. `PageCursors` читає попередній формат і видає курсори `p2_` з прив’язкою до викликача та фільтрів. Строк дії становить 15 хвилин.

Тести з альтернативним сховищем демонструють заміну залежності в алгоритмі; сумісність із даними production окремо вимагає підтримки чинних форматів і транзакційних властивостей. Саме ці умови визначають LSP для портів сервісу.

## Межі сценаріїв

`RegistryCommands` реалізує `ClientRegistration`, `ManagedClientChanges` та `ClientPresentationUpdates`; `RegistryQueries` — `ClientRegistryQueries`. `ClientRegistryQueries` об'єднує `ClientLookup.read`, `ClientLogoQueries.logo`, пошук за банківською прив'язкою та перегляд сторінок. `ManagedClientChanges` об'єднує лише можливості зміни деталей, стану й логотипу, потрібні банківському менеджеру.

`ClientOnboarding` отримує lookup, registration і state change окремо. `ClientSelfService` отримує lookup, logo/presentation updates, членство й дозволи. `ClientCorporateQueries` отримує `ClientLookup`, `ClientLogoQueries` та три порти доступу. HTTP-фільтр використовує лише автентифікацію, `BankAuthorization` — лише дозволи. Контролери приймають `BankClientUseCases`, `CurrentClientQueries` і `ClientSelfServiceUseCases`; gRPC та Kafka теж викликають вхідні порти.

Відмова мутації декларується `@AuditedClientMutation(ClientChange…)`. Межа аудиту зберігає перший аргумент як перевірений `AccessIdentity` або caller; для registry-мутацій четвертий аргумент UUID визначає ресурс. Успішний аудит залишається явним викликом `ClientJournal` у бізнес-транзакції, а вкладені відмови дедуплікуються.

## Сумісність

REST-маршрути, DTO, protobuf-контракти, permission codes та аудиторські дії збережено. [Flyway V8](crypto.md) додає метадані шифрування відповідей і реєстр ключів квитанцій. Для запису потрібен окремий ключ. Для кожної registry-мутації зміна агрегату, registry audit, audit outbox і квитанція залишаються в одній транзакції; читання використовує `REPEATABLE_READ`. Onboarding і далі виконує registration та activation як дві окремі транзакції зі своїми квитанціями.

JSON-байти для SHA-256 REST-відбитків, protobuf-кодування відповіді та ключі ідемпотентності мають попередній формат. Сховище шифрує нові відповіді та читає попередні записи. Replay, повтор поточного стану, збереження незмінених телефону й presentation та видалення відсутнього логотипу не створюють нового SUCCESS-аудиту.

## Перевірка

Команди запуску з кореня сервісу; Java 25, Maven і локально встановлені `obs-messaging`/`obs-audit-api` потрібні для Maven. Повна перевірка також потребує запущеного Docker.

```bash
mvn -B -ntp -Dtest=ArchitectureRulesTest,IdempotentClientMutationsTest,RecordedMutationTest,CorporateAuditBoundaryTest,JpaClientLogoRepositoryTest,JacksonMutationFingerprintCodecTest,GrpcChannelAccessTest,BankAuthorizationTest test
./scripts/verify.sh
```

Перша команда перевіряє архітектурні межі й основні контракти рефакторингу. `verify.sh` установлює сусідні залежності та запускає повний `mvn verify`, включно з HTTP/gRPC, PostgreSQL, конкурентними мутаціями, outbox і Kafka onboarding.

13 жовтня 2026 року повний `mvn clean verify` завершився успішно: 123 тести, 0 failures, 0 errors, 0 skipped. Зібрано виконуваний `target/obs-corporate-service-0.1.0-SNAPSHOT.jar`.
