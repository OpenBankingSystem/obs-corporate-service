# OBS Corporate Service

Реєстр корпоративних клієнтів: ФОП, ТОВ, акціонерні товариства та інші юридичні особи. Зберігає їхні реквізити, адреси, види економічної діяльності та стан картки. Люди, членство, профілі користувачів, рахунки, документи, MFA та правила доступу належать окремим сервісам.

Java 25, Spring Boot 4, PostgreSQL 18, Spring Data JPA, Spring gRPC, Flyway, OpenTelemetry. Один Maven-артефакт `ua.obs:obs-corporate-service`, один `pom.xml` і спільний `src` для REST, gRPC та бізнес-логіки. Доступу до чужих таблиць і залежностей від реалізацій інших сервісів немає. Схема `corporate` переноситься до окремої БД зміною конфігурації підключення.

## gRPC API

Контракт: [client_registry.proto](src/main/proto/obs/corporate/v1/client_registry.proto). Сервіс `obs.corporate.v1.CorporateClientService`.

| Метод | Призначення |
| --- | --- |
| RegisterClient | Створення картки у стані PENDING |
| ReadClient | Привілейоване системне читання за внутрішнім clientId |
| ReadClientForUser | Читання від імені користувача з токеном, перевіркою членства та дозволу |
| LocateBankClient | Пошук за парою providerCode + bankClientId |
| ReplaceClientDetails | Повна заміна реквізитів із перевіркою expectedRevision |
| ChangeClientState | Зміна стану із перевіркою expectedRevision |
| BrowseClients | Перегляд із фільтрами та зашифрованим курсором |

Картка містить тип клієнта, повну й коротку назви, ідентифікатор із країною та схемою (ЄДРПОУ, РНОКПП, паспорт або іноземна реєстрація), банківський ідентифікатор, резидентність, контакти організації, реєстраційні й податкові реквізити, юридичну/поштову адреси та основний і додаткові види економічної діяльності. Реєстраційні дати — календарні; технічні часові позначки — UTC.

Тип, основний ідентифікатор та банківська прив'язка незмінні після створення. Відсутнє optional-поле у ReplaceClientDetails очищає попереднє значення: це повна заміна, а не PATCH.

Клієнт може мати логотип для показу в UI: PNG, JPEG або WebP до 512 KiB. Формат перевіряється за сигнатурою файлу, SVG не приймається. Картка містить лише метадані логотипу (`logo`: mediaType, size, digest — SHA-256 зображення); саме зображення зберігається окремо й віддається REST-каналами. Логотип змінює менеджер банку або користувач компанії з дозволом CORPORATE_LOGO_UPDATE; заміна та видалення змінюють revision і заборонені для закритої картки. ReplaceClientDetails логотип не змінює. Маршрути — у [channel-apis.md](docs/channel-apis.md).

Користувачі компанії самі змінюють некритичні дані: логотип, контактний телефон, веб-сайт і опис (`presentation`). Кожне поле має окремий дозвіл з каталогу Corporate (`CORPORATE_LOGO_UPDATE`, `CORPORATE_PHONE_UPDATE`, `CORPORATE_WEBSITE_UPDATE`, `CORPORATE_DESCRIPTION_UPDATE`). Призначення дозволів людям зберігає Access, Corporate перевіряє їх при кожній зміні та показує користувачу таблицю його дозволів. Деталі й що потрібно в Access — у [permissions.md](docs/permissions.md). gRPC `CorporateClient.presentation` містить website і description лише для читання.

Переходи: PENDING → ACTIVE або CLOSED; ACTIVE → SUSPENDED або CLOSED; SUSPENDED → ACTIVE або CLOSED. CLOSED остаточний; редагування закритої картки заборонено. Повтор поточного стану не змінює revision.

Усі зміни мають idempotencyKey: однаковий запит повертає початкову відповідь; інший запит з тим самим ключем відхиляється. Ключ обмежений викликачем і операцією. Картка, аудит та збережена відповідь записуються атомарно. Row lock і revision захищають від конкурентних змін. Унікальність реєстраційного та банківського ідентифікаторів забезпечує PostgreSQL.

ID клієнтів і локального registry-аудиту генерує PostgreSQL 18 функцією `uuidv7()` під час INSERT. Flyway V2 додає DEFAULT без зміни існуючих ID; Hibernate отримує їх через `@Generated`. Для Kafka AuditEvent локальний пакет `audit` генерує окремий UUIDv7 один раз і зберігає його в outbox для всіх повторів доставки. UUIDv7 розкриває час створення; REST повертає окреме непрозоре clientRef для банківського каналу; клієнтські канали використовують current із перевіреного профілю. Пряме значення UUID у REST не повертається. Курсори захищені AES-256-GCM або AES-256-GCM-SIV, прив'язані до викликача й фільтрів, строк дії — 15 хвилин.

## Ключі та гібридний TLS

[Інструкція для OBS](docs/crypto.md) описує JWKS, гібридний TLS 1.3 на Gateway та між Envoy, випуск P-384 і ротацію ключів Corporate. Перед Flyway V8 підготуйте окремий ключ відповідей та зупиніть старі записувачі.

## Доступ

gRPC використовує обов'язковий mTLS. Ідентичність сервісу береться з єдиного SPIFFE URI SAN довіреного сертифіката. Metadata не замінює ідентичність. CORPORATE_READERS дозволяє системні методи читання, CORPORATE_WRITERS — системні зміни. Для сервісів, що працюють від імені користувача, є окремий CORPORATE_DELEGATED_READERS з доступом лише до ReadClientForUser. Перетин делегованого списку із системними заборонений при старті. Усі списки за замовчуванням порожні; значення — URI SAN через кому, наприклад `spiffe://obs.local/bank-onboarding`.

Це дозволи сервісів. Для REST права конкретної людини під юридичною особою перевіряються викликом окремого сервісу доступу. ReadClientForUser сам перевіряє токен у клієнтському Auth і викликає спільну з REST перевірку членства та дозволу перед читанням БД. Привілейовані системні методи призначені лише для банківських інтеграцій, не для обслуговування користувацьких запитів. Старий CorporateProfileAccessService позначений deprecated і залишений як тимчасовий wire-контракт для інтеграції з поточним Auth; сервер його не реалізує. Перемикання профілів потрібно перевести на контракт сервісу членства/доступу.

## Перевірка й запуск

Для запуску потрібен SunJSSE з `X25519MLKEM768` (перевірено на Temurin 25.0.5.1). [Спільна політика TLS 1.3](../obs-tls/README.md) забороняє класичний обмін ключами. Перед прямим викликом Maven виконайте `mvn -f ../obs-tls/pom.xml install`.

Потрібні Java 25, Maven та запущений Docker:

```bash
./scripts/verify.sh
docker build -f Dockerfile -t obs-corporate-service:0.1.0 ..
```

Інтеграційні тести запускають ізольований PostgreSQL 18 і власний тестовий CA. Перевіряють справжні gRPC-виклики через mTLS, повторні й конкурентні запити, revision, стани, календарні дати, пагінацію та заборону доступу.

Для локальної БД установіть CORPORATE_DB_PASSWORD і виконайте `docker compose up -d postgres`. БД та користувач: obs_corporate, порт localhost:5433. Дані зберігаються у власному volume.

| Змінна сервера | Значення |
| --- | --- |
| CORPORATE_DB_URL | JDBC URL, локально jdbc:postgresql://localhost:5433/obs_corporate |
| CORPORATE_DB_USERNAME, CORPORATE_DB_PASSWORD | Облікові дані власної БД |
| CORPORATE_TLS_CERTIFICATE | Шлях до PEM сертифіката сервера |
| CORPORATE_TLS_PRIVATE_KEY | Шлях до PEM приватного ключа |
| CORPORATE_TLS_CA | Шлях до PEM довіреного CA клієнтських сертифікатів |
| CORPORATE_CURSOR_KEY | Base64 випадкових 32 байтів, спільний для реплік |
| CORPORATE_RECEIPT_KEY | Окремі 32 випадкові байти в Base64 для відповідей на повторні запити |
| CORPORATE_READERS, CORPORATE_WRITERS | Списки дозволених SPIFFE URI SAN |

```bash
SPRING_PROFILES_ACTIVE=dev java -jar target/obs-corporate-service-0.1.0-SNAPSHOT.jar
```

gRPC:9090. HTTP:8080 містить REST-контролери трьох каналів і health-проби. Детальні маршрути й підключення Auth: [channel-apis.md](docs/channel-apis.md). Проби: /actuator/health/liveness та /actuator/health/readiness; readiness перевіряє БД. Логи — JSON у stdout з `traceId`/`spanId` під активним span; logs, traces і metrics також надсилаються через OTLP/HTTP. `CORPORATE_OTLP_ENDPOINT` — базова HTTP адреса колектора (типово `http://localhost:4318`); `CORPORATE_TRACE_SAMPLE_RATE` — частка трасування (типово `1.0`). Налаштування, кореляція, локальний колектор і межа Kafka inbox: [observability.md](docs/observability.md).

[registry.yml](deploy/kubernetes/registry.yml) містить Deployment і Service: непривілейований процес, read-only filesystem, probes, resources та TLS Secret. Перед розгортанням задайте namespace, образ із незмінним тегом/digest, CA/сертифікати, allowlists і Secrets, описані в маніфесті. Розгортання у кластер не виконувалося.

## Експлуатаційні межі

Аудит gRPC записує перевірений SPIFFE workload, операцію й revision; REST-зміни містять перевірений employeeId та sessionId. Передача людського actor через зовнішній gRPC-контракт потребує окремого узгодження. Строки очищення локального аудиту, опублікованих outbox rows та idempotency-відповідей ще не налаштовані. Для читання виданих курсорів залишайте попередній ключ до завершення їхнього строку дії. У production міграції слід виконувати окремою роллю/job, а runtime надати потрібні права на власну схему.

Рішення щодо полів моноліту: [domain-boundaries.md](docs/domain-boundaries.md).

REST реалізовано в Corporate без окремих BFF. Auth і permission-залежності не мають локального bypass: без підключених залежностей відповідний канал недоступний. Клієнтські членства та права реалізовано в сусідньому [obs-corporate-access-service](../obs-corporate-access-service/README.md); підключення описано в його [інструкції](../obs-corporate-access-service/docs/integration.md). Банківські Auth/policy залишаються окремими залежностями. Інтеграційні HTTP-тести Corporate використовують контрольовані gRPC-сервери з mTLS.


## Структура проєкту

```text
pom.xml
src/
  main/
    java/       # REST, gRPC, бізнес-логіка, інтеграції та persistence
    proto/      # protobuf-контракти й генерація gRPC Java-класів
    resources/  # конфігурація та Flyway-міграції
  test/
    java/       # інтеграційні тести REST та gRPC
```

Пакети `ua.obs.corporate` розкладені за шарами DDD; прикладні сценарії та адаптери використовують окремі порти відповідно до SOLID. Рішення, контракти заміни реалізацій і перевірки описані в [solid.md](docs/solid.md).

```text
domain/
  model/              # агрегат Client, самовалідовані value objects (ClientDetails, ClientLogoImage…) та enum-и
  repository/         # ClientReader, ClientLocking, ClientWriter, ClientLogoReader, ClientLogoWriter — вузькі порти
  exception/          # RegistryProblem — доменна помилка
application/
  service/            # RegistryCommands, RegistryQueries, ClientCorporateQueries, ClientSelfService,
                      # BankClientManagement, ClientOnboarding — реалізації сценаріїв
  port/               # вхідні контракти сценаріїв: ClientRegistration, ClientLookup, ClientLogoQueries, ClientStateChanges,
                      # ClientRegistryQueries, BankClientUseCases, ClientSelfServiceUseCases та інші
  command/            # команди й запити сценаріїв (ReplaceClientDetails, ReplaceClientLogo, BrowseClients…)
  access/             # AccessAuthentication, ClientMembership, PermissionAccess (порти), AccessIdentity,
                      # каталоги дозволів ClientPermission і BankPermission
  idempotency/        # ClientMutations, MutationReceipts, ClientSnapshotCodec, ActivationFingerprints,
                      # MutationFingerprintCodec (порти), IdempotentClientMutations, IdempotentRequests
  journal/            # ClientJournal (порт), ClientChange, @AuditedClientMutation — історія й декларація аудиту
  pagination/         # PageCursors (порт), ClientPage, PagePosition
  reference/          # ClientReferences (порт) — непрозоре clientRef банківського каналу
  exception/          # RequestFailure — відмова доступу/формату/залежності без HTTP-кодів
infrastructure/
  persistence/        # JpaClientRepository, JpaClientLogoRepository, JpaMutationReceipts, PersistenceFailures
    entity/           # JPA-сутності *Entity
    repository/       # Spring Data JPA *JpaRepository
  journal/            # AuditedClientJournal — registry_audit + центральний аудит
  integration/        # ExternalCalls, GrpcChannelAccess, HttpDependencyProperties
    authwire/         # згенерований клієнт Auth (access_context.proto)
  serialization/      # JacksonMutationFingerprintCodec — сумісне JSON-кодування відбитка REST-запиту
  security/           # AeadKeyRing, ReceiptCipher, EncryptedClientReferences, EncryptedPageCursors
audit/                # outbox центрального аудиту та аспект відмов
wire/                 # protobuf-контракт, спільний для gRPC і Kafka: ClientWireMapper, ProtobufClientSnapshotCodec,
                      # ProtobufActivationFingerprints, WorkloadPermissions (workload allowlists)
grpc/                 # ClientGrpcEndpoint, GrpcCalls
  security/           # CorporateWorkloadGuard — mTLS SPIFFE identity та allowlist методів
messaging/            # OnboardingCommandHandler — Kafka-адаптер сценаріїв ClientOnboarding
web/                  # REST-контролери
  request/            # вхідні DTO
  response/           # вихідні DTO, включно з ApiErrorResponse
  mapper/             # ClientRequestMapper (DTO → команда), ClientViewMapper (агрегат → DTO)
  audit/              # MutationRoutes — дія та канал аудиту для відмов до сценарію
  exception/          # GlobalExceptionHandler, FailureStatus
  security/           # CorporateHttpSecurity, BankAuthorization, @CurrentUser
```

Залежності спрямовані всередину. `domain` — чиста Java без Spring, Bean Validation і JPA: кожен value object перевіряє свої поля в конструкторі, тому невалідний `ClientDetails` неможливо створити з жодного каналу (порушення — `RegistryProblem` INVALID_REQUEST). Bean Validation лишилась лише на REST DTO як рання перевірка формату. `application` залежить лише від `domain` і власних портів; адаптери `infrastructure` реалізують вузькі контракти збереження, доступу, кодування, курсорів і посилань. `RegistryCommands` виконує зміни, `RegistryQueries` — узгоджене читання, а `IdempotentClientMutations` відповідає за блокування квитанції, відбиток і replay. Правила картки — у агрегаті `Client`: незмінність типу, ідентифікатора й банківської прив'язки, переходи станів, заморожена закрита картка, revision. Репозиторій перетворює порушення обмежень БД і конкурентну revision на `RegistryProblem` усередині транзакції.

REST-контролери лише зв'язують HTTP із прикладними сценаріями через інтерфейси `application.port`: без умов, винятків і enum-ів. Перевірки доступу, ключа ідемпотентності, `clientRef` і відбитка запиту виконує `BankClientManagement`. Перетворення DTO виконують мапери `web.mapper`. REST DTO не містять доменних типів: тип, стан і схема ідентифікатора передаються рядками. gRPC endpoint і Kafka-обробник також залежать від вхідних портів сценаріїв. gRPC endpoint делегує перетворення `ClientWireMapper`, а відповіді й аудит — `GrpcCalls`. Kafka-обробник onboarding лише перевіряє маршрут і workload allowlist, розбирає protobuf і формує відповідь. gRPC і Kafka працюють з одним protobuf-контрактом через пакет `wire` і не залежать один від одного; сценарії «зареєструвати одразу ACTIVE» та «перевірити, що компанія ACTIVE» виконує `ClientOnboarding`. `var` у коді не використовується: типи локальних змінних явні. Ці правила перевіряє `ArchitectureRulesTest`.

`ClientSnapshotCodec` кодує відповіді у protobuf-форматі `CorporateClient`. Перед записом до БД `ReceiptCipher` шифрує ці байти й автентифікує контекст запиту. Вхідні байти для SHA-256 відбитка REST-запиту мають попереднє JSON-кодування `ClientMutationFingerprint` через `MutationFingerprintCodec` та `infrastructure.serialization.JacksonMutationFingerprintCodec`; `application` не залежить від Jackson. Формат ключів квитанцій та відбитків збережено. Нові посилання `c2_` і курсори `p2_` містять алгоритм та ідентифікатор ключа. Читання попередніх форматів підтримується за наявності відповідних ключів.

Тести повторюють ці пакети; спільні тестові утиліти знаходяться в `support`.

Збірка створює один виконуваний Spring Boot JAR: `target/obs-corporate-service-0.1.0-SNAPSHOT.jar`. Окремий Corporate API artifact більше не публікується. Сервіси-споживачі повинні генерувати свої gRPC stubs з контрактів `src/main/proto/obs/corporate/v1`; виконуваний JAR Corporate не слід додавати як Java-бібліотеку. Наявні Maven-залежності інших репозиторіїв від попереднього API artifact потребують окремої міграції. Значення JWT audience `obs-corporate-api` є ідентифікатором доступу, а не Maven-артефактом, і збережене для сумісності з Auth.


## Модель і збереження

Агрегат `domain.model.Client` і його value objects — незмінні records без JPA. JPA-сутності `ClientEntity`, `ClientAddressEntity`, `ClientActivityEntity`, `ClientLogoEntity`, `MutationReceiptEntity`, `RegistryAuditEntity` лише відображають стан; `JpaClientRepository` збирає агрегат із картки, адрес і видів діяльності, а `JpaClientLogoRepository` окремо читає та зберігає зображення. Метадані логотипу зберігаються в рядку `clients`, зображення — в `client_logos` (Flyway V6), тому читання карток і сторінок не завантажує зображення. Веб-сайт і опис компанії — колонки `clients` (Flyway V7). Локальний audit-outbox використовує JdbcTemplate із тим самим DataSource та transaction manager. Кожен handwritten record знаходиться в окремому файлі. Глобальний HTTP handler: `web.exception.GlobalExceptionHandler`; помилки завжди повертаються як JSON `ApiErrorResponse`, також для маршрутів логотипу.

## Центральний аудит через outbox

Локальний пакет `ua.obs.corporate.audit` формує `AuditEvent` за контрактом `obs-audit-api`. Успішна реєстрація, заміна деталей, зміна стану, заміна й видалення логотипу (`CLIENT_LOGO_REPLACED`, `CLIENT_LOGO_REMOVED`) і самообслуговування компанії (`CLIENT_PRESENTATION_REPLACED`) вставляють подію в `corporate.audit_outbox` у транзакції registry разом із бізнес-зміною. Replay та зміна стану на той самий стан не створюють новий SUCCESS. Збій вставки outbox відкочує бізнес-зміну. Відмови після rollback зберігаються через REQUIRES_NEW; mapped HTTP/gRPC mutation validation та access denials теж аудитуються. Звичайні reads не створюють подій.

Сценарій декларує дію через `@AuditedClientMutation(ClientChange…)`. `CorporateAuditBoundary` читає цю декларацію, тому перейменування класу чи методу не змінює аудит, а нова позначена мутація не потребує правок списку методів у аспекті. Вкладені виклики використовують перевірений контекст і спільний маркер відмови.

Фоновий relay читає committed rows батчами та публікує окремий UTF-8 protobuf JSON record для кожної події в `obs.audit.events.v1`. Ключ — clientId, а без нього actorId. `acks=all`, idempotent Kafka producer, lease/fencing та retry з незмінними ID/payload забезпечують at-least-once доставку. Позначення PUBLISHED відбувається лише після ACK. Відправлення не утримує блокування бізнес-транзакції. Pending rows не видаляються автоматично.

Flyway `V5__audit_outbox.sql` створює таблицю. Kafka bootstrap використовує `CORPORATE_KAFKA_BOOTSTRAP_SERVERS`. Relay увімкнений за замовчуванням; `CORPORATE_AUDIT_RELAY_ENABLED=false` вимикає лише доставку, запис outbox продовжується. Налаштування: `CORPORATE_AUDIT_POLL_INTERVAL_MS=1000`, `CORPORATE_AUDIT_BATCH_SIZE=100`, `CORPORATE_AUDIT_PUBLISH_TIMEOUT_MS=10000`.

Перед producers оновити audit consumer та застосувати ClickHouse V2 для ANONYMOUS actor. Docker build context — каталог `banking`; image build сам збирає existing audit API. Спільної producer-бібліотеки або окремого producer-сервісу немає. Результати впровадження всіх OBS сервісів — [implementation report](docs/obs-audit-implementation.md).

У домені, REST та gRPC використовується назва Client: `CorporateClientService`, `clientId`, `clientRef`, `bankClientId`, `/api/bank/v1/corporate/clients`. Flyway V3 перейменовує наявні таблиці, колонки, індекси й constraints на `clients`, `client_addresses`, `client_activities`, `client_id`, `bank_client_id`, зберігаючи дані та UUID defaults. Історичні V1/V2 не змінені, щоб не порушити контрольні суми Flyway. Перейменування API є несумісною зміною: споживачам потрібно оновити stubs, REST-поля й шляхи та коди дозволів `CORPORATE_CLIENT_READ` / `CORPORATE_CLIENT_LIST_ALL`. Раніше видані зашифровані посилання потрібно отримати повторно, оскільки змінився криптографічний контекст їхнього призначення.

Читання для користувача проходить через `application.service.ClientCorporateQueries`: Auth → активне членство → дозвіл профілю → БД. Позитивні рішення про членство не кешуються. Для банківських REST-ендпоінтів `@PreAuthorize` перевіряє `CORPORATE_BANK_ADMIN`, після чого перевіряється дозвіл на дію щодо конкретного клієнта. Деталі інтеграції — у документації каналів.

## Зовнішні виклики та потоки

HTTP обробляється з `spring.threads.virtual.enabled=true`. Усі блокувальні gRPC-виклики Auth та перевірок доступу проходять через `infrastructure.integration.ExternalCalls`: Spring `SimpleAsyncTaskExecutor` створює віртуальний потік на виклик. Переносяться Micrometer/Spring Security контексти й gRPC Context (включно з deadline/cancellation). Власний deadline залежності — 1500 мс; переривання потоку-викликача скасовує очікування й зовнішню задачу. Netty transport продовжує використовувати власні event-loop потоки. JPA-транзакції не переносяться в executor.

`@CurrentUser AccessIdentity` є явним параметром REST-контролерів веб, мобільного та банківського каналів. Власна анотація `web.security.CurrentUser` побудована поверх `@AuthenticationPrincipal`: Spring Security підставляє автентифікований контекст. Анотація не перевіряє членство; окремий AOP-аспект для підстановки аргументу не потрібен. Перевірки членства та дозволів залишаються в прикладному сценарії, спільному для REST і gRPC.

## Kafka onboarding

Команди onboarding обробляються через durable inbox та encrypted reply outbox. Конфігурація, topics, workload allowlists і гарантії доставки: [onboarding-kafka.md](docs/onboarding-kafka.md). За замовчуванням participant вимкнено до налаштування Kafka, caller і ключа.
