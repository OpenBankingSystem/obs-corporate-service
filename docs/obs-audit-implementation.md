# Впровадження аудиту OBS

13 жовтня 2026. Реалізація знаходиться в локальних пакетах `audit` кожного сервісу. Спільної producer-бібліотеки або окремого producer-сервісу немає; існуючий `obs-audit-api` містить wire-контракт.

## Доставка

```text
business mutation + AuditEvent -> власна БД, одна локальна транзакція
                                      |
                               audit_outbox
                                      |
                          вбудований scheduled relay
                                      |
                       obs.audit.events.v1, Kafka ACK
                                      |
                 obs-audit-service, незалежні HOT/COLD groups
```

Кожна подія — окремий UTF-8 protobuf JSON record до 64 KiB, `schemaVersion=1`. Ключ — clientId, а без нього actorId. UUIDv7 та payload створюються один раз при вставці в outbox і не змінюються при повторній доставці.

`AuditOutboxStore.append` вимагає writable transaction із прив'язаним DataSource цього сервісу. Вставка події виконується всередині реальної бізнес-транзакції, після зміни та в межах idempotency action. Збій вставки або валідації outbox відкочує зміну. Replay, no-op та stale lease не створюють повторного SUCCESS зміни.

`DENIED/FAILED` після відкату записуються в REQUIRES_NEW. Якщо відмова комітить security counters або інший змістовний стан, outcome записується разом із цими змінами. AOP та mapped adapter boundaries охоплюють відмови перед/після бізнес-методу; успіх не визначається за фактом повернення контролера. HTTP/gRPC validation та access refusal зберігають початковий статус відповіді, без request body, credentials або token у події.

Relay використовує короткі claim/update транзакції, SKIP LOCKED, lease owner/fencing, `acks=all` та idempotent Kafka client. Надсилання виконується поза транзакцією з блокуваннями БД. `PUBLISHED` встановлюється тільки після ACK. Падіння після Kafka ACK до DB update може дати повтор із тим самим ID: доставка at-least-once, audit consumer дедуплікує.

Наявні неопубліковані попередні rows одного ключа блокують їхніх наступників. Це не створює глобального порядку commit між паралельними транзакціями та сервісами; для причинності використовуються resource revision та occurredAt. Синхронний збій Kafka send перериває подальші send у поточній пачці, щоб max.block.ms не накопичувався для кожного рядка. Затримка retry зростає до 60 секунд; невідправлені rows автоматично не видаляються.

## Сервіси й міграції

| Сервіс | Власна схема | Нова outbox-міграція | Основні сценарії |
| --- | --- | --- | --- |
| obs-auth-service | auth | V8 | Identity, activation, login/logout, refresh/reuse, profile selection |
| obs-backoffice-auth | public | V4 | Employee/roles/MFA/access grants, login/logout при фактичному persisted session write/delete |
| obs-mfa-service | mfa | V3 | Enrollment, challenges, proof outcomes та attempt counters |
| obs-user-profile-service | user_profile | V4 | Profile/settings mutations |
| obs-corporate-service | corporate | V5 | Register/details/state, logo/presentation, HTTP/gRPC mutation validation і access denials |
| obs-corporate-access-service | corporate_access | V4 | Membership/roles/access changes |
| obs-signature-matrix-service | signature | V3 | Matrix, session, OTP/signature, cancellation |
| obs-payment-service | payment | V5 | Payment lifecycle/authorization/bank results, payroll drafts, account-operation insertion |
| obs-account-service | account | V6 | Account registry, UI state, policy/permissions/limits |
| obs-esign-service | esign | V5 | Keys/signatures, authorization intent/result, certificate issuance/delivery/expiry |
| obs-payroll-service | payroll | V4 | Payroll records/runs, documents, payment jobs |
| obs-card-management-service | cards | V3 | Card-command intent/result, controls/wallets, vault lifecycle |
| obs-ticket-service | ticket | V4 | Ticket/messages/attachments/read state, assignment, dictionaries/routing/managers |
| obs-notification-service | notification | V2 | Notification/device/interaction/publication/delivery state |
| obs-onboarding-service | onboarding | V5 | Child workflows і parent migration batches |
| obs-backoffice-service | backoffice | V7 | Власні permission catalog та employee grant/revoke |
| obs-anti-fraud-service | anti_fraud | V5 | Risk/security facts, blocks, decisions/review labels |
| obs-realtime-service | realtime | V2 | Одноразові connection-ticket issue/consume/redeem outcomes |

Gateway передає запити власникам змін; report projections, realtime fan-out та immutable rule receipts не дублюють первинні business facts. Звичайні reads не додаються автоматично до central audit. Existing local security/disclosure logs не переносять секрети в Kafka.

## Контекст і окремі транзакційні сценарії

- Actor є customer/employee UUID, перевіреним SPIFFE workload або явним SYSTEM job. Для неавтентифікованої спроби доданий `ANONYMOUS` із власним UUIDv7; введений login та UUID цільового користувача не видаються за підтвердженого актора.
- Успішний LOGIN потребує authMethod та підтвердженого actor. Anonymous LOGIN SUCCESS consumer відхиляє. Profile дозволений тільки customer actor.
- Session/profile/client зберігаються при переході від verified auth до локальних payment/signing/ticket/notification contexts. Channel визначається з перевіреного principal та фактичного endpoint, без довіри до довільних зовнішніх identity headers.
- Backoffice Auth вставляє login/logout event всередині транзакції Spring Session через `springSessionTransactionOperations`. Callback автентифікації сам по собі не вважається persisted login.
- E-sign зберігає authorization intent до remote call і outcome після нього в різних локальних транзакціях. Certificate delivery та інші conditional updates мають власні transaction + outbox boundaries.
- Notification complete/retry/device invalidation з autocommit переведені в транзакції; zero-row stale lease не дає SUCCESS.
- Realtime використовує окремий непрозорий audit resource ID; сам одноразовий connection ticket у payload не потрапляє. Consumption та перевірка автентифікації — окремі факти.

## Налаштування та rollout

Relay увімкнений за замовчуванням. Основні властивості:

| Властивість | Типове значення |
| --- | --- |
| obs.audit.schema | Власна схема сервісу |
| obs.audit.relay-enabled | true |
| obs.audit.poll-interval-ms | 1000 |
| obs.audit.batch-size | 100 |
| obs.audit.publish-timeout-ms | 10000 |

Kafka bootstrap і TLS/SASL параметри використовують існуючий `spring.kafka` configuration. Service environment bindings описані в локальних README/docs. `relay-enabled=false` зупиняє тільки публікацію, запис подій продовжується. Тестові contexts без Kafka вимикають лише relay.

Послідовність rollout:

1. Оновити audit consumer і застосувати ClickHouse `V2__anonymous_actor.sql` в HOT та COLD. V1 checksum і числові значення старих actor types збережені.
2. Застосувати нові Flyway outbox migrations owner-сервісів та оновити їхні застосунки.
3. Перевірити Kafka `obs.audit.events.v1`, producer доступ і consumer quarantine/backlog. Поведінка бізнес-запиту залежить від власної БД; доставка в Kafka та ingestion відбуваються окремо.

Docker та verify scripts встановлюють existing audit API перед збіркою owner. Context Docker build — каталог `banking`; restricted Docker ignore files пропускають лише потрібні sources/dependencies.

Published rows зберігаються до окремо визначеної retention/cleanup політики. При недоступності власної БД запис відмови теж може бути неможливим; це повідомляється технічним diagnostic без request content. Ambiguous commit не повинен створювати безумовний FAILED, який суперечить можливому committed SUCCESS: відомі completion-uncertainty exceptions пропускаються для подальшої звірки.

## Перевірки

Підсумок актуальних Surefire reports після повних прогонів та повторних перевірок змінених сценаріїв: **1505 тестів, 0 failures, 0 errors, 0 skipped**. Це результати окремих сервісних прогонів; повторні запуски тієї самої тестової suite не додаються до кількості.

| Сервіс | Тести |
| --- | ---: |
| obs-auth-service | 52 |
| obs-backoffice-auth | 163 |
| obs-mfa-service | 14 |
| obs-user-profile-service | 54 |
| obs-corporate-service | 96 |
| obs-corporate-access-service | 48 |
| obs-signature-matrix-service | 93 |
| obs-payment-service | 112 |
| obs-account-service | 109 |
| obs-esign-service | 63 |
| obs-payroll-service | 100 |
| obs-card-management-service | 122 |
| obs-ticket-service | 44 |
| obs-notification-service | 182 |
| obs-onboarding-service | 33 |
| obs-backoffice-service | 46 |
| obs-anti-fraud-service | 98 |
| obs-realtime-service | 52 |
| obs-audit-service | 24 |
| **Разом** | **1505** |

Перевірено такі гарантії:

- Business write та outbox комітяться або відкочуються разом; примусовий збій INSERT в outbox відкочує бізнес-зміну. Read-only transaction та транзакція іншого DataSource не приймаються.
- Refusal зберігається після rollback; replay/no-op, stale delivery lease та вкладені boundaries не створюють повторної події. Rollback не встановлює committed marker; помилка відповіді або telemetry після commit не додає суперечливий FAILED.
- Реальний Kafka ACK переводить row у PUBLISHED; broker failure лишає його для retry, payload/ID не змінюються, lease owner захищає від застарілого publisher. Синхронний send failure не множить broker timeout на розмір пачки.
- Ранні HTTP/gRPC validation/authentication/access refusals зберігають verified context або ANONYMOUS. PostgreSQL-перевірки ticket/messages/attachments підтверджують company attribution без тексту й вкладень у payload.
- Backoffice persisted session та LOGIN мають спільну транзакцію; збій session/outbox не залишає успішного LOGIN. Notification delivery update та antifraud outcome мають коректний факт, operation та outcome.
- Наскрізні тести використовують справжні PostgreSQL, Kafka та ClickHouse. Audit consumer дедуплікує повтор нового anonymous event у HOT і COLD; mTLS API повертає його та дозволяє actor filter.

Успішно побудовані Docker images для corporate, user-profile, payment, account, e-sign, payroll, cards, ticket та antifraud. Для всіх 18 owner-сервісів перевірено наявність локального store/relay/API dependency/outbox migration, Docker source paths та синтаксис shell scripts. Контрактні snapshots Backoffice звірені з owner-контрактами. Незалежний фінальний огляд corporate та audit consumer не знайшов блокувальних помилок. Зміни знаходяться в локальних робочих каталогах; rollout у середовище не виконувався.
