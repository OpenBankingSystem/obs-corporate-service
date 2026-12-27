# Логування та телеметрія Corporate

Сервіс пише SLF4J/Logback-події як JSON у stdout і паралельно надсилає їх через OTLP/HTTP. Traces і метрики теж експортуються через OTLP. `traceId` — 32 hex-символи, `spanId` — 16; це стандартні ID OpenTelemetry, а не ID SQL-транзакції.

## Конфігурація

| Змінна | Типове значення | Призначення |
| --- | --- | --- |
| `CORPORATE_OTLP_ENDPOINT` | `http://localhost:4318` | Базовий URL OTLP/HTTP колектора, без `/v1/*` і кінцевого `/`. |
| `CORPORATE_OTLP_LOGS_ENDPOINT` | `${CORPORATE_OTLP_ENDPOINT}/v1/logs` | За потреби окремий повний URL для логів. |
| `CORPORATE_OTLP_TRACES_ENDPOINT` | `${CORPORATE_OTLP_ENDPOINT}/v1/traces` | За потреби окремий повний URL для traces. |
| `CORPORATE_OTLP_METRICS_ENDPOINT` | `${CORPORATE_OTLP_ENDPOINT}/v1/metrics` | За потреби окремий повний URL для метрик. |
| `CORPORATE_OTLP_LOGS_ENABLED` | `true` | Експорт логів; вимкнення залишає JSON у stdout. |
| `CORPORATE_OTLP_TRACES_ENABLED` | `true` | Експорт traces; вимкнення залишає локальне трасування та кореляцію логів. |
| `CORPORATE_OTLP_METRICS_ENABLED` | `true` | Експорт метрик. |
| `CORPORATE_TRACE_SAMPLE_RATE` | `1.0` | Семплювання нових traces: 100% за замовчуванням. Рішення upstream щодо семплювання продовжується. |
| `CORPORATE_LOG_LEVEL` | `INFO` | Рівень root logger. |
| `CORPORATE_ENVIRONMENT` | `local` | Атрибут `deployment.environment.name`. |

Приклад для колектора у кластері:

```bash
export CORPORATE_OTLP_ENDPOINT=http://otel-collector:4318
export CORPORATE_ENVIRONMENT=production
export CORPORATE_TRACE_SAMPLE_RATE=1.0
```

Порт `4318` використовує OTLP/HTTP із protobuf-повідомленнями; `4317` зазвичай призначений для OTLP/gRPC. Налаштований сервіс використовує HTTP. Для захищеного колектора можна задати HTTPS URL і стандартні Spring-властивості `management.opentelemetry.logging.export.otlp.headers`, `management.opentelemetry.tracing.export.otlp.headers`, `management.otlp.metrics.export.headers`. Облікові дані передаються через конфігурацію середовища/Secret.

JSON у stdout створює штатний `StructuredLogEncoder` Spring Boot у форматі `logstash`. `OpenTelemetryAppender` надсилає ті самі події через керований Spring `SdkLoggerProvider`; передаються і структуровані SLF4J key/value поля. JSON stdout та OTLP є двома способами доставки однієї події: якщо колектор також читає stdout, слід вибрати один шлях імпорту логів, щоб уникнути дублів.

## Контекст і записи

HTTP продовжує W3C `traceparent` або створює новий trace. Завершення запиту, включно з відмовами автентифікації та помилками, пишеться всередині server span. У відповіді є `X-Trace-Id`. Запис містить `traceId`, `spanId`, `event`, метод, шаблон маршруту, статус і тривалість. Для запитів, які відхилено до визначення маршруту, `http.route` дорівнює `UNMATCHED`.

Приклад скороченого JSON:

```json
{"message":"HTTP request completed","level":"INFO","service_name":"obs-corporate-service","traceId":"4bf92f3577b34da6a3ce929d0e0e4736","spanId":"00f067aa0ba902b7","event":"http.server.request.completed","http.request.method":"GET","http.route":"/api/bank/v1/corporate/clients/{clientRef}","http.response.status_code":200,"duration_ms":12}
```

Вхідні та вихідні gRPC-виклики використовують штатні Micrometer interceptors Spring gRPC. Вихідні вручну створені Auth/policy канали також отримують observation interceptor. `ExternalCalls` переносить Micrometer та gRPC Context у віртуальний потік. gRPC completion logs мають поточні ID, назву сервісу/методу, напрям, статус і тривалість; для transport callbacks повторно відкривається scope того самого span. Перевірка workload виконується всередині server observation, тому відмови також трасуються.

Kafka transport observation увімкнена для KafkaTemplate та listener factories, включно з вручну створеними адаптерами. Worker/publisher jobs, обробка onboarding-команд і audit relay мають власні spans. Обробка команди є дочірнім span активного worker; ідентифікатори `messageId`, `workflowId`, `commandId` додаються як атрибути trace, а не як висококардинальні мітки метрик. Audit events заповнюють `traceId` активного сценарію; для відкладених відмов він захоплюється до виходу зі scope.

**Межа durable inbox:** поточний `obs-messaging` не зберігає Kafka trace headers у БД. Після цього переходу trace продюсера не відновлюється; фонова обробка має новий trace, а кореляція між спробами доступна через ID повідомлення/процесу. Для єдиного наскрізного trace через inbox потрібна міграція спільної бібліотеки зі збереженням та відновленням `traceparent`/`tracestate`.

Логи під активним span автоматично мають `traceId` і `spanId` через MDC; scope очищається після операції. Startup/shutdown та інші записи поза span не мають цих ID — вигадані значення не додаються. Семплювання traces не є семплюванням логів: JSON-записи з ID залишаються доступні навіть для несемпльованого trace.

У completion logs немає тіла запиту, Authorization, access token, сирих clientRef чи query string. HTTP trace convention також прибирає сирий URL і залишає шаблон маршруту. Метрики охоплюють HTTP/gRPC/Kafka, JVM і пул з'єднань; окремі SQL statements не інструментуються й не записуються.

## Локальна перевірка доставки

У `compose.yml` додано необов'язковий профіль `telemetry`. Колектор приймає всі три сигнали й показує їх через debug exporter; він придатний для локальної перевірки, а не для постійного сховища та пошуку.

```bash
docker compose --profile telemetry up -d otel-collector
docker compose logs -f otel-collector
```

Compose очікує `CORPORATE_DB_PASSWORD` із звичайного налаштування сервісу. Для JVM на хості типовий endpoint уже правильний: `http://localhost:4318`. Для JVM у Docker-мережі використовуйте `http://otel-collector:4318`.

Після запуску сервісу перевірити кореляцію можна навіть без Auth:

```bash
curl -i http://localhost:8080/api/web/v1/corporate/current \
  -H 'traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01'
```

Очікується `401`, `X-Trace-Id: 4bf92f3577b34da6a3ce929d0e0e4736` і completion log з тим самим trace та новим server span ID. Колектор пересилає сигнали до вибраного backend, наприклад системи для пошуку логів і traces; адреса колектора сама по собі не створює таке сховище.

Експорт телеметрії виконується асинхронно з обмеженими чергами й timeout. JSON stdout залишається локальним джерелом, якщо колектор недоступний. OTLP telemetry не має транзакційної гарантії доставки бізнес-аудиту: durable `audit_outbox` і його гарантії залишаються окремими.

## Перевірки

Тести охоплюють HTTP traceparent/MDC/response header/відмови/async completion, gRPC server → virtual thread → Auth client propagation, scope cleanup, background spans та trace ID у durable audit. `OtlpLoggingIntegrationTest` запускає локальний HTTP collector, отримує реальний `/v1/logs` protobuf-запит і перевіряє ті самі trace/span ID та JSON-поля. `TelemetryBootstrapIntegrationTest` запускає повний `CorporateApplication` із реальною автоконфігурацією tracing, production `logback-spring.xml` і мостом OTLP; перевіряє кореляцію HTTP-відмови та надходження всіх трьох сигналів до локального receiver.

```bash
./scripts/verify.sh
```

Звичайні тести вимикають мережеві OTLP exporters через `src/test/resources/application.properties`; тести доставки вмикають власний локальний receiver.

13 жовтня 2026 року `mvn -B -ntp verify` пройшов: 144 тести, 0 failures, 0 errors, 0 skipped; виконуваний JAR зібрано. Compose-профіль перевірено через `docker compose config`, а конфігурацію локального колектора — командою `otelcol validate` в контейнері.

Джерела: [Spring Boot 4.0 — logging](https://docs.spring.io/spring-boot/4.0/reference/features/logging.html), [observability](https://docs.spring.io/spring-boot/4.0/reference/actuator/observability.html), [OTLP log bridge](https://spring.io/blog/2025/11/18/opentelemetry-with-spring-boot/), [конфігурація Collector](https://opentelemetry.io/docs/collector/configuration/).
