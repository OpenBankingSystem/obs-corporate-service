# Огляд аудиту OBS сервісів

Дата: 12 жовтня 2026. Обсяг: огляд поточного коду, сценаріїв і прогалин; впровадження продюсерів не виконувалося.

Цей документ фіксує початковий стан до впровадження. Після погодження локальних пакетів `audit` розпочато реалізацію; актуальні результати наведені в [звіті впровадження](obs-audit-implementation.md).

## Висновок

`obs-audit-service` уже реалізує приймання подій із Kafka, перевірку контракту, карантин, дедуплікацію та незалежне зберігання HOT/COLD. У перевірених бізнес-сервісах немає залежності `obs-audit-api`, центрального audit-outbox або публікації `AuditEvent` у `obs.audit.events.v1`. Локальні журнали та черги частково є, але центральний аудит ними не заповнюється.

Узгоджено локальний пакет `audit` у кожному сервісі, який володіє змінами, із власними outbox writer та фоновим Kafka relay. Окрема producer-бібліотека або producer-сервіс не потрібні. Спільним залишається контракт `AuditEvent`. Успішна зміна та audit-outbox мають комітитися в одній локальній транзакції. Відмова/помилка після відкату записується окремою транзакцією. AOP може допомогти описувати сценарій і обробляти відмови, але сама наявність аспекту не забезпечує цих гарантій.

## Чинний контракт

Джерела: [правила виробників](../../obs-audit-service/docs/events.md), [AuditEvent proto](../../obs-audit-service/api/src/main/proto/obs/audit/v1/audit_event.proto), [валідація події](../../obs-audit-service/app/src/main/java/ua/obs/audit/domain/event/AuditEvent.java), [валідація актора](../../obs-audit-service/app/src/main/java/ua/obs/audit/domain/event/Actor.java).

| Поле / властивість | Вимога |
| --- | --- |
| Топік і формат | `obs.audit.events.v1`; raw UTF-8 protobuf JSON, `schemaVersion=1`, до 64 KiB |
| Kafka key | `clientId`, а без нього `actor.id` |
| Ідентифікатор | Канонічний UUIDv7; незмінний під час повторів доставки |
| Час | Час фіксації дії/відмови, а не публікації; мікросекунди |
| Результат | `SUCCESS`, `DENIED`, `FAILED` |
| Причина | Для `DENIED`/`FAILED` обов'язковий стабільний `UPPER_SNAKE_CASE`; для `SUCCESS` відсутня |
| Актор | `CUSTOMER_USER`/`EMPLOYEE` — UUID; `WORKLOAD` — SPIFFE; `SYSTEM` — ім'я job |
| Контекст | Обов'язковий channel; optional session, profile, client, auth method, IP, device, trace |
| Успішний LOGIN | Обов'язковий `access.authMethod` |
| Ресурс | Тип, технічний ID, ревізія після зміни, якщо ресурс версійний |
| Attributes | До 16 технічних пар; без персональних даних і секретів |

Операції контракту: `CREATE`, `UPDATE`, `DELETE`, `LOGIN`, `LOGOUT`, `SIGN`, `SUBMIT`, `CANCEL`. Перенесення, видачу і відкликання можна описувати конкретними `action`, не додаючи автоматично нових enum: наприклад `TICKET_REASSIGNED / UPDATE`, `PERMISSION_GRANTED / CREATE`, `PERMISSION_REVOKED / DELETE`, `CERTIFICATE_DELIVERED / UPDATE`. Для статусного відкликання ресурсу може підходити `UPDATE` або `CANCEL`; відповідність слід зафіксувати в каталозі подій.

Звичайні GET/list/read не аудитуються. Назва методу або HTTP-метод не є критерієм: `markRead`, notification `view/click` та одноразовий certificate `download` змінюють збережений стан.

## Матриця сервісів — власників змін

У кожному рядку нижче відсутня доставка до центрального аудиту. Опис «є журнал» означає лише локальний журнал.

| Сервіс | Сценарії для аудиту | Що вже є / головна прогалина |
| --- | --- | --- |
| `obs-auth-service` | Входи з паролем/MFA, виходи, refresh/reuse, створення та блокування identity, видача activation grant, активація, відкликання сесії, вибір profile | Локальний аудит у stores; onboarding Kafka outbox. Відмови workflow неповні; refresh reuse позначено `SUCCESS` і потребує розділення відмови refresh та успішного revoke |
| `obs-backoffice-auth` | Password/MFA/OIDC login, logout, створення/блокування employee, reset/enrollment MFA, зміни ролей, видача access token | Локальний AuditService; Kafka/outbox немає. Login/logout audit не атомарний із persisted Spring Session; OIDC і низка відмов не покриті |
| `obs-mfa-service` | Початок/підтвердження enrollment, видача challenge, перевірка, invalid/expired/exhausted proof | Локальний журнал і risk gRPC outbox; результат перевірки іноді комітиться разом із лічильниками. Винятки до/під час перевірки не покриті |
| `obs-user-profile-service` | Створення/оновлення profile, settings | Локальний audit та receipt у `ProfileStore.mutate`; onboarding outbox. Відмови validation/identity/revision не покриті |
| `obs-corporate-service` | Реєстрація клієнта, заміна деталей, зміна стану, включно з onboarding | `CorporateRegistry` записує `registry_audit` у бізнес-транзакції; відмови відсутні; caller не передає повний контекст |
| `obs-corporate-access-service` | Видача/зміна membership, блокування/відновлення/відкликання, створення/зміна ролей і дозволів | Локальні записи в транзакціях `REQUIRES_NEW`; onboarding outbox. Загальний replace приховує конкретні grant/revoke переходи |
| `obs-signature-matrix-service` | Заміна матриці, створення signing session, OTP, підпис, cancel | Локальний журнал у `MatrixStore.mutate`; немає центральних відмов. Треба розділяти acting workload, signer і цільового користувача |
| `obs-payment-service` | Create/replace/ready/cancel/submit/retry/authorize, bank status, payroll payment creation, account operation insertion, результати dispatcher | Локальна `payment_history`; `dispatch_outbox` виконує банківські команди. `BankAccountOperations.record` не має навіть локального аудиту |
| `obs-account-service` | Register/replace, rename/main account, зміна policy/limits/access rules | Локальний `policy_audit` лише для policy. `AccountRegistry` register/replace/rename/setMain не має аудиту; перевірений caller втрачається |
| `obs-esign-service` | Подання/approve/reject/block/revoke ключа, signing request, verified signature, authorization intent/result, issuance/import/delivery/expiration | Локальні `esign.events`; кілька окремих commit навколо remote call. Issuance та деякі failure/retry updates не мають audit і працюють через autocommit |
| `obs-payroll-service` | Project/employee/compensation/report/time changes, calculate/finalize, документи upload/revise/revoke, payment job result | Локальний загальний `<kind>_SAVED`; document mutations та payment job outcomes не мають аудиту. `payroll_payment_job` — бізнес-черга |
| `obs-card-management-service` | Order, activation/suspension/resume/close/replace, controls/limits, wallet changes, bank result, vault enrollment/confirmation/revoke/rotate/renew | `card_audit`, `vault_card_audit`; `card_command` — бізнес-черга. Requested intent слід відрізняти від виконання банком; vault IDs UUIDv4 |
| `obs-ticket-service` | Create/claim/reassign/resolve/reject/close, read-state changes, reply/note, attachment upload, group/topic/routing/manager changes | Є transactional realtime gRPC outbox для частини ticket events; audit Kafka немає. Dictionaries/managers не покриті цим outbox; principal втрачає session |
| `obs-notification-service` | Create, view/click state, publish, device register/remove, delivery sent/failed/skipped, invalidation | Є DB state і delivery jobs; audit відсутній. Транзакції переважно в repository; complete/retry/invalidateDevice — autocommit |
| `obs-onboarding-service` | Workflow create/progress/completion/rejection/failure, activation/migration outcomes, parent migration batch | Є child workflow `onboarding.audit_events` та outbox до `obs.onboarding.events.v1`; це інший контракт і топік. Parent migration batch не має такого локального аудиту |
| `obs-backoffice-service` | Власний каталог permissions create/update/delete, employee grant/revoke | Локальний `audit_log`. Proxy `BusinessAudit` пише ATTEMPT/SUCCESS/UNKNOWN навіть для reads; ці outcomes не відповідають центральному контракту |
| `obs-anti-fraud-service` | Block place/lift, review resolve, auth-decision label, automatic protection block, persisted risk decisions/outcome/security receipts | Транзакції всередині `TransactionOperations`; аспект після public return запізниться. `labelAuthentication` потребує explicit transaction |

## Конкретні точки підключення та особливості

### Авторизація, користувачі й права

- Auth: `IdentityStore.provision`, `IdentityAdministrationStore.setStatus`, `ActivationService.issue/activate`, `SessionStore.openAuthenticatedSession/rotateRefreshSecret/revokeSession`. Відмови слід охопити на межі `AuthenticationWorkflow.beginLogin/verifyMfa/refresh/logout/selectProfile`. Для успішного password+TOTP login потрібен `PASSWORD_TOTP`. Idempotent provisioning і незмінений status не повинні створювати новий факт зміни.
- Backoffice Auth: `EmployeeAdminService.create/disable/resetMfa/updateRoles/createBootstrap`, `ChallengeService.create/verify/enroll`, `AuthController.login/logout`, `AccessTokenService.issue`, `EntraSuccessHandler` та OAuth failure handler. AuditService, що приєднався до транзакції, втрачає запис при її rollback. Login success зараз передує збереженню Spring Session, logout — видаленню сесії: потрібна узгоджена межа session persistence + outbox. Також не покриті rate-limit, missing/expired challenge, IP mismatch та access denial.
- MFA: `MfaRegistry.beginEnrollment/confirmEnrollment/beginChallenge/verifyChallenge`. Повернуті invalid/expired/exhausted результати можуть комітити attempt counters: `DENIED` треба записати з цими змінами в тій самій транзакції. Для винятків, що відкотили зміни, потрібен окремий запис після rollback.
- User profile: `ProfileStore.create/update/updateSettings`, insertion усередині `mutate` callback поряд із receipt. Не серіалізувати profile/settings у attributes.
- Corporate Access: `AccessRegistry.grant/replace`, `RoleRegistry.register/replace`. Додатково описати семантику membership revoke/block/reactivate та змін дозволів, не обмежуватися одним загальним action `REPLACE`.
- Signature matrix: `MatrixOperations.replaceMatrix/startSession/recordOtp/recordSignature/cancelSession`, insertion усередині `MatrixStore.mutate`. Matrix revision не слід видавати за revision signing session.

### Клієнт

Примітка до історичного огляду: після рефакторингу 13 жовтня 2026 року `CorporateRegistry` замінено на `RegistryCommands` і `RegistryQueries`. Посилання нижче веде до поточної реалізації мутацій; опис початкового стану збережено. Актуальну структуру описано в [solid.md](solid.md).

[CorporateRegistry](../src/main/java/ua/obs/corporate/application/service/RegistryCommands.java) має три бізнес-мутації: `register`, `replace`, `changeState`. Поточний private `audit` уже знаходиться всередині transaction та idempotency action. Це придатна точка для додаткового explicit outbox append.

Replay receipt та `changeState` без зміни вже повертаються без нового локального audit: цю властивість треба зберегти. Validation/revision/idempotency errors та відмови HTTP/gRPC security зараз не потрапляють у журнал. HTTP caller `http:bank:<uuid>` слід перетворити на `EMPLOYEE` та передати session/channel; gRPC/onboarding caller — на перевірений `WORKLOAD` SPIFFE. У [AccessIdentity](../src/main/java/ua/obs/corporate/application/access/AccessIdentity.java) user/session/profile/client є, але до registry передається лише строковий caller.

### Платежі та рахунки

- [PaymentOperations](../../obs-payment-service/src/main/java/ua/obs/payment/application/PaymentOperations.java): `create/createUah/replace/ready/cancel/submit/retry/authorize/bankStatus`; existing `audit` поряд із `payment_history` — точка same-tx insertion. `validate`, `get/list/history` не є змінами. Не переносити local read-access log `BackofficePaymentReads` автоматично в центральний журнал.
- `PayrollPaymentOperations.create`: існуючий synthetic `machinePrincipal` не є authenticated customer. Actor — перевірений workload, а не цей UUID.
- `BankAccountOperations.record`: audit тільки для нової вставки операції; повтор idempotent insertion не є новою дією.
- `PaymentDispatchStore.claim/complete`: фіксувати змістовний dispatch/status result з actor `SYSTEM/payment-dispatcher`. Lease housekeeping сам по собі не потребує окремої бізнес-події. No-op/stale lease completion не має давати `SUCCESS`.
- [AccountRegistry](../../obs-account-service/src/main/java/ua/obs/account/application/AccountRegistry.java): `register/replace/rename/setMain` мають транзакції, але немає журналу. `AccountGrpcEndpoint` не передає verified caller; `AccountUiOperations.rename/setMain` втрачає `AccessIdentity` перед registry. Потрібен typed audit context.
- `AccountPolicyStore.replace/replaceForBackoffice` уже записує `policy_audit` у транзакції; `BackofficeAccountOperations.replace` зберігає receipt. Це інша група змін, її треба зберегти поряд із аудитом registry.

### Підписи й видача сертифікатів

- `KeyRegistry.submit/change/event`: append усередині existing `TransactionTemplate` callback; тільки коли ресурс змінився.
- [SigningOperations](../../obs-esign-service/src/main/java/ua/obs/esign/application/SigningOperations.java): `register/sign/addSignature/testSign/authorize/completeAuthorization/reconcilePendingAuthorizations`. `createPayment` і `sign` делегують іншим методам — не створювати дублікат на кожному рівні.
- `authorize` комітить intent, викликає payment service, потім комітить outcome окремо. Потрібні події кожної фактичної локальної зміни. Зовнішній `SUCCESS` навколо всього методу не описує ці commit. Terminal failure/retry-counter updates зараз мають autocommit.
- `CertificateIssuanceService.create/refresh/importContainer/download/cleanupExpiredSecrets`. `download` споживає одноразову delivery та переводить стан у `DELIVERED`, отже потребує mutation audit.
- [IssuanceRepository](../../obs-esign-service/src/main/java/ua/obs/esign/issuance/IssuanceRepository.java): `reserve/begin/consume/cleanup` уже мають transaction callback; `generated/requests/pending/ready/refreshFailed/stillPending/failed` потребують транзакції для state update + outbox. Подія тільки після conditional UPDATE, що реально змінив рядок.

### Зарплата й картки

- `PayrollRegistry.createProject/updateProject/createEmployee/updateEmployee/compensation/reports/time/report/calculate/finalizeRun`; existing `save/store.audit` — hook. Частина методів із назвами report/time змінює записи, тому їх не можна виключати за назвою. Замість єдиного `<kind>_SAVED` потрібні конкретні create/update/calculate/finalize actions.
- `PayrollDocumentService.store/upload/revise/revoke` має транзакції без audit; delegator `store/revoke` не повинен дублювати подію внутрішнього mutation.
- `JdbcPaymentJobs.complete/fail`: аудит змістовних результатів payment draft creation/failure поряд зі станом job; не кожної lease операції.
- `CardRegistry.order/requestChange/enqueue`: успішно поставлений command означає прийнятий намір, а не успішно видану/активовану картку.
- `BankCommandLedger.retry/received/callback/apply`: фінальні card/command outcomes уже мають local audit; змістовний `AWAITING_BANK` перехід не покритий. `SYSTEM/bank-dispatcher` для background; перевірений workload для callback.
- `VaultService.enroll/confirm/revoke/rotate/renew`: existing vault append, але event IDs UUIDv4 несумісні з central UUIDv7. `resolve` розкриває decrypted card data і вже має локальний security audit; включення disclosure до central слід окремо визначити, не серіалізуючи card data.

### Тікети й повідомлення

- [TicketService](../../obs-ticket-service/src/main/java/ua/obs/ticket/application/TicketService.java): `create/claim/markRead/reassign/resolve/reject/close/replyClient/replyManager/note` уже transactional. `markRead` змінює readAt, response-time та status — це `UPDATE`.
- `AttachmentService.uploadClient/uploadManager` — додавання attachment; list/download звичайного вкладення не є mutation.
- `TicketAdministration.createGroup/updateGroup/createTopic/updateTopic/upsertRouting/syncManager`: останній включає створення/перенесення менеджера між групами, activation/deactivation і vacation changes.
- `TicketEvents` має `MANDATORY` та `ticket.event_outbox`, але там protobuf binary для realtime gRPC; це не `AuditEvent`. `AuthContextJwtDecoder` втрачає перевірений `sessionId` — його треба зберігати в principal.

### Нотифікації

- [NotificationService](../../obs-notification-service/src/main/java/ua/obs/notification/application/NotificationService.java): `create/view/click/registerDevice/removeDevice`; `owned/inbox/unreadCount` — reads.
- [JdbcNotificationRepository](../../obs-notification-service/src/main/java/ua/obs/notification/infrastructure/persistence/JdbcNotificationRepository.java): транзакції відкривають `create/interact/publishDue/registerDevice/removeDevice`, а не application service. Append після повернення з repository буде вже після commit.
- `complete/retry/invalidateDevice` працюють із JDBC autocommit: для delivery state + audit треба додати local transaction. Умовне оновлення зі stale lease та zero changed rows не дає успішної події.
- `DeliveryWorker` має sent, terminal failed, skipped/device removed, retry та invalid device outcomes. Actor create — перевірений producer SPIFFE; actor background delivery — SYSTEM job. Отримувач не є актором відправлення.
- Create `ON CONFLICT DO NOTHING` не повинен створювати другий `NOTIFICATION_CREATED`; repeated view/click треба відрізнити від реальної зміни.
- `GrpcAccessAuthenticator` перевіряє session/profile/client, але поточний `AccessIdentity` зберігає лише user/realm: частина атрибуції втрачається.

## Допоміжні сервіси та межі відповідальності

| Сервіс | Роль в аудиті |
| --- | --- |
| `obs-api-gateway` | Передавати довірений контекст кінцевого клієнта; не дублювати кожний business SUCCESS. `EdgeRequestFilter` та `TrustedForwardingHeadersFilter` уже прибирають підроблені forwarding/identity headers і встановлюють IP socket peer. Topology із зовнішнім proxy потребує визначеного trusted edge |
| `obs-realtime-service` | Projection/fan-out не повторює бізнес-факти producer. `ConnectionTicketService.issue/redeem` змінює одноразові security tickets через autocommit; варто включити issuance/redemption outcomes у security scope |
| `obs-statement-service` | ClickHouse projections та ordinary statement reads не повторюють payment/account audit. Security audit export потребує окремої явної політики |
| `obs-rule-service` | Немає mutable rule administration; є immutable migration decision receipts у messaging transaction. Не дублювати аудит зміни клієнта, який належить onboarding/corporate owner |
| `obs-messaging` | Спільна бібліотека onboarding transport, не producer AuditEvent |
| `obs-audit-service` | Приймач і query API; producer hooks додаються до власників змін |

Backoffice proxy company/customer/membership/account/fraud calls не замінює аудит у сервісі — власнику БД. Він може мати окремий факт власної операції, але не повинен видавати transport success за confirmed owner mutation. Onboarding lifecycle і зміни corporate/auth/profile — різні факти з узгодженою correlation.

Onboarding `MigrationCoordinator.beginBatch/processBatch/refreshBatch` окремо створюють і змінюють parent migration batch; child `WorkflowStore` audit його не покриває. `OnboardingWorkflow.response` може видавати activation secret навіть через GET, а `WorkflowStore.receiptRead` записує лише локальний `RECEIPT_READ`: включити цей сценарій до рішення про security disclosure, без самого secret у події.

Anti-fraud також створює власні збережені факти в `AssessAuthenticationRisk.assess`, `AssessPaymentRisk.assess`, `ReportAuthenticationOutcome.report`, `RecordSecurityEvent.record`. Їх треба відрізнити від первинної login/payment дії іншого сервісу; idempotent replay decision/receipt не має створювати нову подію створення.

## Чому поточні outbox не можна використати напряму

[ReliableKafkaStore](../../obs-messaging/src/main/java/ua/obs/messaging/ReliableKafkaStore.java) вимагає активної транзакції та має придатні lease/retry patterns. Однак він працює з authenticated encrypted `ReliableMessage`; [MessagingPublisher](../../obs-messaging/src/main/java/ua/obs/messaging/MessagingPublisher.java) відправляє лише onboarding command/reply topics. Audit consumer очікує raw protobuf JSON іншої схеми. Такий envelope у audit topic потрапить у карантин.

Так само `payment.dispatch_outbox`, `payroll_payment_job`, `cards.card_command`, ticket realtime outbox та MFA risk outbox мають інші призначення, destinations і payload. Наявність слова outbox не означає готовність аудиту.

## Рекомендована інтеграція

У кожному owner-сервісі створюється локальний пакет `audit`, наприклад `ua.obs.corporate.audit` або `ua.obs.payment.audit`. Код доставки знаходиться в самому сервісі та збирається разом із ним. Повторення невеликого інфраструктурного коду — свідомий компроміс заради незалежних збірок і релізів; повторно реалізовувати контракт подій не потрібно.

Орієнтовний склад пакета:

- `AuditContext` — типізована атрибуція підтвердженого актора й доступу.
- `AuditEventFactory` — побудова події за чинним контрактом `AuditEvent`.
- `AuditOutboxWriter` — вставка в outbox у бізнес-транзакції.
- `AuditFailureRecorder` — окрема транзакція для відмови після rollback.
- `AuditOutboxRelay` — читання pending rows за таймером, batched Kafka publication та retry.

AOP додається локально там, де він забезпечує потрібні межі виконання. Для existing transaction callbacks достатньо явного виклику writer. Наявний `obs-audit-api` описує лише wire-контракт; спільного модуля реалізації producer немає.

Для кожної локальної реалізації зберігаються однакові гарантії:

1. Typed context із перевірених user/employee identity, SPIFFE caller або SYSTEM job; actor, subject/resource та client не змішуються. Session/channel/profile/auth method передаються явно через HTTP/gRPC/worker boundary.
2. Побудова й перевірка AuditEvent із safe action/reason codes; UUIDv7 один раз, UTF-8 byte limit, без серіалізації arguments чи exception messages.
3. `append` у writable transaction саме того DataSource/transaction manager, який змінює бізнес-дані. Перевірки «десь активна transaction» недостатньо. Збій validation/outbox INSERT має відкотити зміну.
4. Окрема таблиця audit-outbox у схемі кожного owner. Мінімум: sequence, event_id, Kafka key, незмінний payload, state, attempts, available_at, lease_owner/until, created_at, published_at. Міграції додаються новими версіями Flyway.
5. Relay claim із lease/fencing, повторними спробами та обмеженою затримкою/backoff, Kafka `acks=all` та idempotence. Публікація поза бізнес-транзакцією; `PUBLISHED` тільки після broker ACK, зі звіркою lease owner. Вичерпання retry budget не повинно видаляти невідправлену подію: потрібні збереження рядка та alert.
6. При втраті ACK або падінні між Kafka ACK та DB update можливий повтор із тим самим event ID/payload/key. Це at-least-once; consumer дедуплікує. Kafka idempotence не створює exactly-once між PostgreSQL і Kafka.
7. Failure recorder після підтвердженого rollback використовує реальний `REQUIRES_NEW` через інший Spring bean або TransactionTemplate. Якщо DENIED результат комітить security counters, його подія записується в тій самій транзакції й не дублюється зовнішнім handler.
8. Метрики backlog/oldest pending/retry/failure, alert на stalled relay та consumer quarantine; retention published rows і процедура розбору poison rows. Аудит не семплується як tracing.

Для наявних explicit TransactionTemplate/TransactionOperations найпростіша перевірювана точка — append усередині їхніх callbacks. Для transactional registry — поряд із наявним audit/history insertion, після фактичної зміни та в межах idempotency handling.

### Вимоги до AOP

- Один `@Around`, поставлений усередині transaction advisor, може вставити подію до commit, але не побачить commit exception. Поставлений зовні, побачить commit exception, але успішний `proceed` повернеться вже після commit. Потрібні explicit same-tx insertion + outer failure boundary або перевірена transaction synchronization.
- Участь у зовнішній транзакції означає, що method return ще не commit, а caught exception ще не completed rollback. Треба враховувати фактичне transaction completion.
- Private methods і self-invocation обходять Spring proxy. Аудит не можна покладати лише на annotation внутрішнього helper/delegator.
- gRPC endpoint може повертати `void`, перехоплювати виняток і робити `observer.onError`; aspect на поверненні такого endpoint помилково побачить success. Потрібен бізнес-результат, а не факт повернення контролера.
- Returned DENIED/FAILED value objects потребують outcome mapping навіть без exception. Security filters/guards можуть відхилити запит до бізнес-методу: потрібен окремий denial hook для потрібних сценаріїв.
- `AFTER_COMMIT` запис успішної події в новій транзакції залишає вікно втрати і не виконує вимогу atomic outbox.

## Рішення, потрібні перед повним впровадженням

1. **Невідомий актор під час входу.** Поточний контракт не має ANONYMOUS. Невідомий/неавтентифікований login attempt не можна правдиво записати як customer/employee UUID, SYSTEM job чи вигаданий workload. Навіть знайдений за login цільовий користувач не є підтвердженим актором. Потрібна явна модель anonymous attempt або reporter/subject. Зміну контракту спочатку має підтримати consumer; інакше новий actor enum піде в карантин.
2. **Сесії Backoffice Auth.** Визначити атомарну межу створення/видалення persisted session разом із outbox; сам success/logout callback не гарантує стану сесії.
3. **Порядок подій.** SKIP LOCKED і паралельні relay можуть опублікувати пізніший рядок того самого Kafka key раніше за leased/retrying попередній. Або серіалізувати публікацію per key, або явно дозволити arrival reordering і відновлювати причинність за resource revision/occurredAt. UUIDv7/sequence до commit не задають загальний порядок commit.
4. **Невизначений commit.** При ambiguous commit / STATUS_UNKNOWN не можна безумовно записати FAILED: бізнес-зміна та success outbox могли комітитися. Потрібна звірка за receipt/resource, щоб не створювати суперечливі факти.
5. **Security disclosure/export.** Окремо визначити, чи включає центральний журнал vault resolve, report export, onboarding activation-secret disclosure і realtime security tickets. Звичайні reads не включати автоматично.

Під час недоступності самої БД відмову неможливо гарантовано зберегти в її outbox. Це межа гарантії outbox; потрібен operational alert, без заміни доменної причини довільним exception text.

## Дані, які не можна переносити в аудит

Не серіалізувати passwords, OTP/proofs, access/refresh/push tokens, ключі, signing containers, PAN/IBAN/account numbers, payment purpose/payload, names/emails, document/message/notification content, attachment filenames, довільні reason strings. Навіть `userAgent` та attributes підпадають під контракт. Використовувати IDs, revisions, контрольовані status/type codes і перевірений access context.

Local caller strings `user:<uuid>`, `http:bank:<uuid>`, `<workload>/user/<uuid>`, `user:<uuid>:<profile>` не є central actor ID. Їх треба замінити на типізовані поля; не застосовувати permissive parsing як доказ автентифікації.

## Послідовність робіт після огляду

1. Узгодити actor/attempt модель і каталог action/outcome; реалізувати та перевірити локальний пакет `audit` в одному owner-сервісі як початковий зразок. Далі перенести відповідний код у пакети `audit` інших сервісів із локальними schema, context mapping і налаштуваннями; окрему producer-бібліотеку не виділяти.
2. Підключити auth/backoffice-auth/MFA, права доступу та підписи, payments/accounts; окремо перевірити session та multi-commit сценарії.
3. Підключити corporate/profile, payroll/cards, tickets/notifications, onboarding/backoffice/anti-fraud; додати контекст у principals, commands та worker calls.
4. Перевірити репрезентативні події кожного producer через справжній audit consumer і quarantine; rollout із producer ACL на audit topic та backlog monitoring.

## Критерії приймання впровадження

- Успішна реальна зміна і outbox комітяться разом; rollback прибирає обидва записи.
- Збій INSERT/validation audit-outbox не залишає unaudited business commit.
- Відмова після rollback залишається в окремому outbox; DENIED із committed counters не дублюється.
- Idempotent replay, no-op та stale lease не створюють новий SUCCESS зміни.
- Returned failure, security filter denial і commit-time error класифікуються правдиво.
- Kafka outage зберігає pending rows; crash/lease expiry повторює незмінний event ID/payload; кілька relay не гублять події.
- Реальні події login/logout, grant/revoke, payment sign/submit/result, ticket reply/reassign, notification delivery та issuance delivery проходять consumer validation.
- Контекст зберігає підтвердженого actor/session/profile/client/channel; у payload немає секретів або змісту бізнес-документів.

## Перевірки під час цього огляду

- `obs-audit-service/scripts/verify.sh`: **BUILD SUCCESS, 22 tests, 0 failures/errors/skipped**, включно з Testcontainers Kafka та ClickHouse, mTLS, quarantine, deduplication, pagination й routing HOT/COLD.
- Auth, Backoffice Auth, MFA, User Profile, Corporate Access, Signature Matrix: `mvn -q -DskipTests package` успішний; це build check, не запуск тестів цих сервісів.
- Ticket і Notification: `mvn -q -DskipTests compile` успішний; повні тести повторно не запускалися.
- Payment/Account/E-sign/Payroll/Cards та допоміжні сервіси: source inspection; їхні test suites під час цього огляду не запускалися.
- Бізнес-код не змінювався. Додано лише цей звіт. У репозиторіях є значні попередні uncommitted/untracked реалізації; вони збережені.
