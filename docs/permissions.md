# Дозволи Corporate для користувачів компанії

Corporate визначає значення своїх дозволів і перевіряє їх у кожній захищеній операції. Призначення людям (ролі компанії, ALLOW/DENY у membership) і рішення зберігає obs-corporate-access-service. Corporate щоразу питає його через `CheckProfilePermission` з userId, profileId і legalEntityId перевіреного контексту. Рішення не кешуються.

## Каталог, версія 1

Джерело — [ClientPermission](../src/main/java/ua/obs/corporate/application/access/ClientPermission.java). Пари featureCode/action — стабільний контракт з Access. Назва й опис — тексти для UI.

| featureCode / action | Назва | Що дозволяє |
| --- | --- | --- |
| CORPORATE_DETAILS_READ / READ | Перегляд картки компанії | Читання картки, опису, контактів і логотипу. Потрібен також для будь-якої зміни, бо відповідь показує картку |
| CORPORATE_LOGO_UPDATE / UPDATE | Зміна логотипу | PUT і DELETE `/current/logo` |
| CORPORATE_PHONE_UPDATE / UPDATE | Зміна номера телефону | Зміна `phone` у PUT `/current/presentation` |
| CORPORATE_WEBSITE_UPDATE / UPDATE | Зміна веб-сайту | Зміна `website` у PUT `/current/presentation` |
| CORPORATE_DESCRIPTION_UPDATE / UPDATE | Зміна опису | Зміна `description` у PUT `/current/presentation` |

Користувач компанії може змінювати лише некритичні дані. Реквізити, ідентифікатори, адреси, податкові дані, email організації та стан картки змінює тільки банк. Нова пара, зміна значення чи видалення пари збільшує `CATALOGUE_VERSION`.

## Таблиця дозволів користувача

`GET /api/{web|mobile}/v1/corporate/current/permissions` повертає весь каталог у порядку таблиці вище з `granted` для поточного користувача:

```json
{
  "catalogueVersion": 1,
  "permissions": [
    {"featureCode": "CORPORATE_DETAILS_READ", "action": "READ", "title": "Перегляд картки компанії", "description": "…", "granted": true},
    {"featureCode": "CORPORATE_LOGO_UPDATE", "action": "UPDATE", "title": "Зміна логотипу", "description": "…", "granted": false}
  ]
}
```

Кожен рядок — окреме свіже рішення Access, тож таблиця одразу відображає зміну ролі чи DENY. Запит потребує активного членства. Недоступність Access повертає 503, а не частину таблиці. Таблиця лише для показу: кожна зміна знову перевіряє дозволи на сервері.

Таблицю інших працівників для власника компанії будує адміністративний UI з даних Access (членства, ролі, overrides) і цього каталогу.

## Перевірка змін

PUT `/current/presentation` — повна заміна `phone`, `website`, `description`. Дозвіл потрібен лише для поля, значення якого відрізняється від збереженого. Тому форма може надсилати незмінені поля, які користувач не має права редагувати. Якщо бракує хоча б одного потрібного дозволу, нічого не змінюється: 403 `ACCESS_DENIED`. Запит без змін не збільшує revision.

## Що потрібно в Access

Access приймає в ролях і overrides лише пари свого контрольованого каталогу (`PolicySnapshot.ALL_SUPPORTED_PERMISSIONS`) і відповідає `allowed=false` на невідому пару. Поки чотири пари `CORPORATE_*_UPDATE/UPDATE` не зареєстровані там, зміни відхиляються з 403: Corporate відмовляє за замовчуванням. Для запуску в Access потрібно:

- додати чотири пари в каталог, щоб `ListPermissionDefinitions` показав їх адміністративному UI;
- вирішити початкові grants ролей компанії міграцією, наприклад надати всі чотири OWNER. Існуючі ролі не отримують нові пари автоматично.
