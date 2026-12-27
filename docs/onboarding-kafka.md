# Kafka onboarding participant

`CORPORATE_VALIDATE` → ReadClientRequest/CorporateClient; приймається лише ACTIVE. `CORPORATE_REGISTER_ACTIVE` → RegisterClientRequest/CorporateClient; реєстрація та активація мають окремі durable receipts з ключами commandId і commandId-activate.

Сценарії виконує `application.service.ClientOnboarding`: `registerActive` реєструє картку й активує її двома транзакціями, `activeClient` повертає картку лише в стані ACTIVE. `messaging.OnboardingCommandHandler` — лише адаптер: маршрут, workload allowlist, розбір protobuf, коди відповіді та розподіл на REJECTED і повтор.

Контракт з onboarding не залежить від того, де виконується сценарій, і має лишатися незмінним:

| Що | Значення |
| --- | --- |
| Тіло SUCCESS | `CorporateClient` protobuf; onboarding перевіряє clientId, стан ACTIVE, revision та нормалізовані тип, назву, ідентифікатор і банківську прив'язку |
| Коди REJECTED | `COMMAND_ROUTE_DENIED`, `WORKLOAD_ACCESS_DENIED`, `COMMAND_PAYLOAD_INVALID`, `IDEMPOTENCY_KEY_MISMATCH`, `COMMAND_OPERATION_UNSUPPORTED`, `COMPANY_NOT_ACTIVE`, `CORPORATE_<RegistryProblem>`; onboarding зберігає код як failure_reason |
| Повтор | Недоступність БД та інші технічні збої кидають виняток, команда повторюється |
| Квитанції | Ключі commandId і commandId-activate. Відбиток активації — байти `ChangeClientStateRequest`, як у попередніх релізах (`ProtobufActivationFingerprints`). Зміна цих байтів зламає повтор команд, що впали під час деплою: вони отримають `CORPORATE_IDEMPOTENCY_CONFLICT` |

Сумісність байтів відбитка і повтор команди, записаної попереднім обробником, перевіряють `ProtobufActivationFingerprintsTest` та `CorporateRegistryIntegrationTest`.

Типово команди надходять у `obs.onboarding.commands.corporate.v1`, відповіді — у `obs.onboarding.replies.v1`. Репліки використовують одну групу `obs-onboarding-corporate-v1`. Використовується спільний artifact `ua.obs:obs-messaging:0.1.0-SNAPSHOT`, який збирається незалежно, без service API dependencies.

Увімкнення: `CORPORATE_ONBOARDING_KAFKA_ENABLED=true`, `CORPORATE_KAFKA_BOOTSTRAP_SERVERS`, `CORPORATE_ONBOARDING_KEY` (Base64, рівно 32 випадкові байти), `CORPORATE_ONBOARDING_CALLER` (точний URI SPIFFE технічного onboarding workload). Такий самий participant key налаштовується на onboarding як `obs.messaging.keys.corporate`. Caller обов'язково має належати наявним allowlists `CORPORATE_READERS` для перевірки, `CORPORATE_WRITERS` для реєстрації/активації. Порожні списки відмовляють у доступі. Мапування trusted onboarding producer на caller задане локально, payload його не визначає.

Kafka ACL дозволяє цьому учаснику читати лише власний commands topic/group і записувати replies; onboarding producer має окремі credentials. TLS/SASL задаються стандартними `spring.kafka` properties (`SPRING_KAFKA_PROPERTIES_SECURITY_PROTOCOL`, SASL/TLS settings) через secret configuration. Ключ учасника зберігається у secret manager, окремо від інших participant keys. Command і reply bodies — protobuf у AES-256-GCM envelope з authenticated routing headers. Персональні дані й activation secret не потрапляють у plaintext Kafka payload або diagnostic messages.

Доставка щонайменше один раз. Receiver зберігає encrypted inbox до підтвердження Kafka offset. Worker викликає наявну бізнес-операцію поза inbox transaction. Stable commandId дорівнює idempotency_key protobuf запиту, тому після crash між business commit і reply commit повторна команда повертає domain receipt. Завершення inbox і encrypted reply outbox фіксуються однією транзакцією. Publisher підтверджує доставку після broker acknowledgment з `acks=all` та idempotent producer; broker failure залишає запис для наступної спроби. Лізи відновлюються після crash. Повторний messageId із іншим fingerprint відхиляється.

Відомі бізнес-помилки повертають durable REJECTED з безпечним кодом. Недоступність БД/мережі та невідомі runtime помилки залишають команду для повтору. Помилкові broker envelopes не відкидаються і не підтверджуються. Ряди inbox/outbox автоматично не видаляються. Реальна збереженість залежить також від PostgreSQL backups та Kafka replication/retention; topics слід створити до запуску, з replication factor 3, min.insync.replicas 2 та unclean.leader.election.enable=false.

`scripts/verify.sh` спочатку встановлює sibling `obs-messaging`, потім запускає suite сервісу. Для Docker build використовуйте `banking` як context; тести виконуються перед збіркою image.

## Ротація ключа

Для переходу на `obs.onboarding.commands.corporate.v2` і `obs.onboarding.replies.v2` див. [інструкцію OBS Messaging](../../obs-messaging/README.md#onboarding-key-rotation). Налаштуйте `obs.messaging.key-rings.corporate` з обох боків. Завершіть поточні workflow перед зміною топіка. Зберігайте попередні ключі читання для повторної доставки й резервних копій.
