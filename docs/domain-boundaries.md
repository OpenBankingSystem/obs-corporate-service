# Межі корпоративного реєстру

Для аналізу реквізитів використано Company та CompanyKved з ebank-processor-service. Нові API, доменні типи, Spring Data JPA persistence та міграції написані окремо; модель і методи моноліту не переносилися. Агрегат домену — `domain.model.Client`; JPA-сутності поточного сервісу — ClientEntity, ClientAddressEntity, ClientActivityEntity, ClientLogoEntity, MutationReceiptEntity та RegistryAuditEntity.

| Поля моноліту | Рішення |
| --- | --- |
| externalBankId, providerId | BankReference: ідентифікатор із явно визначеним провайдером |
| companyTypeCode | Доменний kind та optional bankTypeCode для upstream |
| name, legalName | shortName, legalName |
| edrpou | Identifier із countryCode, scheme та value; ФОП може використовувати TAX_NUMBER або PASSPORT |
| taxId, taxRegistrationNo/Date | Блок Taxation |
| stateRegistrationNo/Date/Place | Блок Registration |
| countryId, адресні поля, actualAddress | Country code, legalAddress та postalAddress; без ID чужого довідника |
| email, phone | Контакти організації |
| isResident | Обов'язкова явна резидентність |
| mainKvedCode/Name, kveds | Основний та додаткові види економічної діяльності |
| status, closedAt | Власний життєвий цикл картки |
| createdAt, updatedAt | UTC timestamps та revision |
| registrationDate | Не дублюється: державна реєстрація у Registration, створення картки у createdAt |
| directorFullName, contactPersonName/Phone, companyUsers | Сервіс людей та зв'язків із клієнтом |
| companyLogoFileId, logoFileId | Власний логотип клієнта: метадані в картці (`logo`), зображення в `client_logos`. Окремого файлового сервісу в OBS немає; посилання на чужі файли не зберігаються |
| mfaEnable, mfaVerifiers, ipList, ipListType | MFA, політики доступу та anti-fraud у відповідних сервісах |
| createdBy, updatedBy, deletedBy | Без FK до чужих користувачів; gRPC workload audit, у REST — перевірений банківський userId |
| deletedAt | Фізичного видалення немає; використовується CLOSED |

Рахунки та документи зберігають clientId як міжсервісне посилання без FK до таблиць Corporate. Дані клієнта отримують через gRPC. Corporate не створює користувачів, не запрошує їх і не видає дозволів FeatureCode. Адаптер банківського ядра має викликати registry API; синхронізація з ядром ще не реалізована.

У новій моделі використовується загальна назва «вид економічної діяльності»: `EconomicActivity`, поля `primary_activity` та `additional_activities`, атрибути `code` і `name`. Назви не прив’язані до конкретного класифікатора; формат коду не обмежується шаблоном КВЕД. Згадки CompanyKved і mainKvedCode/Name у таблиці вище — лише точні назви джерел старого моноліту.
