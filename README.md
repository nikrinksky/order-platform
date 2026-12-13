# Order Platform

Микросервисная платформа управления заказами.

## Структура проекта

```
order-platform/
├── api-gateway/         # API Gateway
├── auth-service/        # Сервис аутентификации
├── user-service/        # Сервис пользователей
├── product-service/     # Сервис товаров
├── inventory-service/   # Сервис инвентаря
├── order-service/       # Сервис заказов
├── notification-service/# Сервис уведомлений
├── common-security/     # Общая JWT-аутентификация для всех сервисов
├── common-events/       # Avro-схемы событий и сгенерированные классы
├── common-grpc/         # protobuf-контракт и сгенерированные gRPC-стабы
├── outbox-spring-boot-starter/ # Транзакционный outbox для публикации в Kafka
├── monitoring/          # Prometheus, Grafana, Loki, Vector, Jaeger (метрики, логи, трейсы)
├── helm/order-platform/ # Helm-чарт: сервисы, инфраструктура и мониторинг для k3d
├── scripts/             # Импорт образов в k3d и вспомогательные скрипты
├── .secrets/dev/        # секреты dev-окружения для кластера (в git только шаблон)
├── docker-compose.yaml  # Конфигурация Docker Compose
├── pom.xml              # Root POM файл
└── mvnw                 # Maven Wrapper
```

## Требования

- **Java 17** (или выше)
- **Maven 3.8+** (или используйте Maven Wrapper `mvnw`)
- **Docker & Docker Compose** (для запуска инфраструктуры и тестов)
- **k3d, kubectl, Helm 3** — только для запуска в Kubernetes (см. раздел «Kubernetes»)

## Быстрый старт

### Запуск через Docker Compose (Рекомендуется)

**Сначала задайте секреты.** Без `JWT_SECRET` вход не работает: `login` отвечает `401` даже на
верный пароль, и никакой причины в ответе нет — она видна только в логе auth-service. Файл
`.env` добавлен в `.gitignore`, поэтому в репозитории его нет.

```bash
# 1. Секреты (обязательно). Скопируйте шаблон и заполните значения.
cp .env.example .env
#    JWT_SECRET  - не короче 32 символов
#    POSTGRES_PASSWORD / REDIS_PASSWORD - пароли инфраструктуры
#    ADMIN_EMAIL / ADMIN_PASSWORD - первый администратор (см. ниже)

# 2. Сборка и запуск. Образы собираются из исходников (multi-stage Dockerfile), поэтому
#    предварительный "mvn package" не нужен: "docker compose build" работает на чистом клоне.
#    Сборка внутри образа повторяется до трёх раз (.mvn/docker-build.sh): зеркало Maven иногда
#    обрывает загрузку крупного jar, и без повтора падал весь образ.
#    Число попыток меняется переменной MAVEN_BUILD_ATTEMPTS.
docker compose up -d --build

# Схемы баз создаются самими сервисами при старте (auth-service и user-service применяют
# schema.sql из spring.sql.init), отдельный скрипт инициализации не нужен.

# Остановка
docker compose down

# Остановка с удалением volumes
docker compose down -v

# Просмотр логов
docker compose logs -f

# Запуск с dev-инструментами (pgAdmin, mongo-express и т.д.)
docker compose --profile dev up -d
```

> В Windows PowerShell вместо `cp` используйте `Copy-Item .env.example .env`.

### Локальный запуск (для разработки)

Для локального запуска микросервисов как Java процессов используйте PowerShell скрипты:

```powershell
# Запуск всех сервисов в отдельных окнах
.\run-all-local.ps1

# Или только инфраструктуры (если хотите запустить сервисы в IDE)
.\dev-up.ps1
```

**Для подробной информации о локальном запуске см. [LOCAL_RUN.md](LOCAL_RUN.md)**

**Для устранения проблем см. [TROUBLESHOOTING.md](TROUBLESHOOTING.md)**

### Запуск в Kubernetes (k3d + Helm)

Тот же стек разворачивается в локальный кластер k3d одной командой. Нужны `k3d`, `kubectl` и
Helm 3 (`winget install k3d.k3d Kubernetes.kubectl Helm.Helm`), Docker Desktop — как и для compose.

```bash
# 1. Освободите порты: compose и кластер публикуют одни и те же
docker compose down

# 2. Секреты: JWT_SECRET и первый администратор. Нужны до установки: auth-service объявляет
#    jwt.secret как ${JWT_SECRET} без значения по умолчанию и не стартует без него
cp .secrets/dev/platform.env.example .secrets/dev/platform.env   # заполните значения

# 3. Кластер, образы, namespace, Secret и чарт
make k3d-up

# Применить изменённые секреты к уже работающему кластеру (перезапускает поды)
make inject-secrets

# Удаление кластера вместе с данными
make k3d-down
```

В PowerShell те же шаги выполняют `./k3d-up.ps1`, `./inject-secrets.ps1` и `./k3d-down.ps1`.
Порты хоста можно переопределить, если 8080/3000/9090/16686/8025 заняты:
`make k3d-up GATEWAY_PORT=9080 GRAFANA_PORT=3300`.

После запуска доступны: шлюз и Swagger UI на http://localhost:8080, Grafana на
http://localhost:3000, Prometheus на http://localhost:9090, Jaeger на http://localhost:16686,
MailHog на http://localhost:8025.

**Что поднимается.** Один Helm-чарт `helm/order-platform` в namespace `order-platform`:
7 сервисов, 4 инстанса PostgreSQL (`postgres`, `user-db`, `inventorydb`, `orderdb`), MongoDB,
Redis, Redpanda, Schema Registry, MailHog и весь мониторинг — Prometheus с теми же правилами
алертов, Grafana с теми же datasources и дашбордом, Loki, Jaeger и Vector.

**Почему сервисы не пришлось менять.** Имена Service в чарте повторяют имена контейнеров в
compose (`postgres`, `user-db`, `mongodb`, `redpanda`, …), поэтому образы запускаются с уже
существующим профилем `docker` и ни один `application.yml` не правился.

**Образы не тянутся из registry.** `make k3d-up` собирает их через `docker compose build` и
загружает в кластер скриптом `scripts/import-images.{sh,ps1}`: он идёт через containerd
(`docker save` → `ctr images import --platform linux/amd64`). Штатный `k3d image import` для
multi-arch образов (redpanda, schema-registry, mailhog) молча падает с `content digest not found`,
и поды потом полчаса висят в `ContainerCreating`, пытаясь скачать образ из Docker Hub.
Вместе с сервисами импортируются и образы инфраструктуры и мониторинга, поэтому первый старт
не зависит от скорости Docker Hub.

**Секреты.** `make k3d-up` создаёт Secret `platform-secrets` из `.secrets/dev/platform.env`
(файл в `.gitignore`, в репозитории только шаблон) до установки чарта: без `JWT_SECRET`
auth-service не стартует. `make inject-secrets` делает то же самое и перезапускает поды — им
нужен рестарт, чтобы прочитать изменившиеся значения.

**Данные.** Тома — PVC на классе `local-path`, который k3d ставит по умолчанию: данные переживают
перезапуск пода, но удаляются вместе с кластером (`k3d cluster delete`).

**Отличия от compose.** Vector в кластере читает не Docker-сокет, а файлы подов через API
(`kubernetes_logs` с фильтром по метке `app.kubernetes.io/part-of=order-platform`); Redis и
PostgreSQL имеют по одному тому на инстанс и стратегию `Recreate`, потому что том `ReadWriteOnce`
нельзя смонтировать в два пода. Полному стеку нужно около 7 ГБ памяти Docker Desktop.

**Две ловушки Kubernetes, из-за которых чарт выглядит странно.**

- `enableServiceLinks: false` у подов. Kubernetes сам создаёт переменные `<SERVICE>_PORT` и
  `<SERVICE>_SERVICE_HOST` для каждого Service в namespace, и Service с именем `schema-registry`
  даёт `SCHEMA_REGISTRY_PORT` — а стартовый скрипт образа Schema Registry считает эту переменную
  устаревшей настройкой порта и завершается с кодом 1.
- `startupProbe` у сервисов. Контекст Spring Boot на узле с ограниченными ресурсами поднимается
  минуту-две, и liveness-проба успевала убить под до того, как приложение начнёт отвечать. Со
  startup-пробой остальные две ждут первого успешного ответа.

## Тестирование

### Локальное тестирование (Windows)

Интеграционные тесты поднимают собственные контейнеры (Testcontainers), поэтому внешняя база для
них не нужна - достаточно запущенного Docker Desktop:

```powershell
# Unit-тесты
.\mvnw.cmd test

# Unit + интеграционные тесты на реальных Postgres/MongoDB
.\mvnw.cmd verify -Pintegration-tests
```

Профиль `integration-tests` обязателен: без него `skipITs=true` и failsafe-тесты пропускаются.

**Примечание:** На Windows нужен корректно настроенный Docker Desktop - Testcontainers работает
через его pipe. Внешние контейнеры из docker-compose больше не используются: тесты всегда поднимают
свои, чтобы результат не зависел от того, что уже запущено на машине.

### CI тестирование (Linux)

В CI (GitHub Actions) интеграционные тесты запускаются через профиль `integration-tests`:

```bash
mvn verify -Pintegration-tests
```

Testcontainers на Linux работают без проблем через Unix socket `/var/run/docker.sock`.

### Проверки Helm-чарта

Отдельная job `helm` в пайплайне смотрит на `helm/order-platform`: без неё сломанный шаблон
доходил до `dev`, потому что ни одна другая проверка чарт не читает.

```bash
helm lint --strict helm/order-platform

helm template order-platform helm/order-platform --namespace order-platform > /tmp/default.yaml
helm template order-platform helm/order-platform --namespace order-platform \
  --set monitoring.prometheus.enabled=false --set monitoring.grafana.enabled=false \
  --set monitoring.loki.enabled=false --set monitoring.jaeger.enabled=false \
  --set monitoring.vector.enabled=false > /tmp/minimal.yaml

kubeconform -strict -summary -kubernetes-version 1.31.5 /tmp/default.yaml /tmp/minimal.yaml
```

Локально те же шаги выполняет `make helm-check`. `kubeconform` в стек не входит — его нужно
поставить отдельно (`winget install Kubernetes.kubeconform` или бинарник из
[релизов](https://github.com/yannh/kubeconform/releases)).

Что именно ловят проверки:

- `helm lint --strict` — ошибки и **предупреждения** шаблонов: без `--strict` Helm печатает
  `WARNING` и всё равно выходит с кодом 0, поэтому пропущенное значение проходило молча;
- два рендера — ветки `{{- if .Values.monitoring.*.enabled }}`: с включённым мониторингом
  проверяется основной путь, с выключенным — тот, где объекты не создаются, и ошибка вроде
  ссылки на значение из включённой ветки видна только во втором;
- `kubeconform -strict` — соответствие схеме Kubernetes: неизвестное поле (`nodePorts` вместо
  `nodePort`) считается ошибкой. Версия схемы зафиксирована (`1.31.5`, как в k3d), чтобы выход
  новой версии Kubernetes не ломал чарт, который в кластер ставится.

### Тестирование в IntelliJ IDEA

**Вариант 1: Через Maven** (Рекомендуется)

1. Откройте окно **Maven** в IntelliJ IDEA
2. Разверните `auth-service` → `Lifecycle` → `test`
3. Дважды кликните на `test` для запуска тестов

**Вариант 2: Напрямую через IDE**

1. Убедитесь что Docker Desktop запущен и доступен
2. Настройте Docker в IntelliJ IDEA:
   - **Settings** → **Build, Execution, Deployment** → **Docker**
   - Docker engine URL: `npipe:////./pipe/docker_engine`
   - Нажмите **Test Connection** для проверки
3. Запустите тесты через IDE (Run → Run...)

**Вариант 3: Только unit-тесты**

Интеграционным тестам нужен Docker (Testcontainers поднимает Postgres/MongoDB сам). Если Docker
недоступен, запускайте unit-тесты: они работают на встроенной H2 и внешних сервисов не требуют.

```powershell
.\mvnw.cmd test
```

Для подробной информации см. [TESTING.md](TESTING.md)

## Конфигурация

Каждый сервис имеет следующие профили:

- **default** - локальная разработка (использует localhost)
- **docker** - запуск в Docker (использует имена сервисов)
- **dev** - разработка с подключенными dev-инструментами

### Переменные окружения

Основные переменные для каждого сервиса:

- `JWT_SECRET` - **обязательна**: общий секрет подписи JWT (не короче 32 символов). Задаётся в `.env`,
  без неё `login` возвращает `401` даже на верный пароль
- `ADMIN_EMAIL` / `ADMIN_PASSWORD` - **первый администратор**. auth-service создаёт эту учётную запись
  при старте с ролью `ROLE_ADMIN`. Без неё админа можно получить только SQL-ом: регистрация всегда
  выдаёт `ROLE_USER`, а создавать товары/остатки и двигать заказы может только админ/менеджер.
  Если переменные пусты, bootstrap пропускается
- `SPRING_PROFILES_ACTIVE` - активный профиль (docker/dev)
- `SPRING_DATASOURCE_URL` - JDBC URL для PostgreSQL
- `SPRING_DATA_REDIS_HOST` - хост Redis
- `SPRING_KAFKA_BOOTSTRAP_SERVERS` - сервер Kafka (redpanda:9092 в Docker)
- `GRPC_SERVER_PORT` - порт gRPC-сервера inventory-service (по умолчанию `9095`) и
  product-service (по умолчанию `9096`)
- `INVENTORY_GRPC_ADDRESS` - адрес gRPC inventory-service для order-service
  (`static://localhost:9095` локально, `static://inventory-service:9095` в Docker и Kubernetes)
- `PRODUCT_GRPC_ADDRESS` - адрес gRPC product-service для api-gateway
  (`static://localhost:9096` локально, `static://product-service:9096` в Docker и Kubernetes)
- `NOTIFICATION_EMAIL_ENABLED` - отправлять ли письма из notification-service. По умолчанию `false`
  (локальный запуск без почтового сервера), в `docker-compose` включено и письма уходят в MailHog
- `SPRING_MAIL_HOST` / `SPRING_MAIL_PORT` - SMTP-сервер для notification-service
  (`mailhog:1025` в Docker)
- `GATEWAY_TRUSTED_PROXIES` - адреса прокси через запятую, которым api-gateway верит заголовок
  `X-Forwarded-For`. По умолчанию пусто: порт шлюза опубликован напрямую, и заголовок от
  произвольного клиента игнорируется (иначе один клиент выдавал бы себе новый bucket rate-limiter'а
  на каждый запрос)
- `NOTIFICATION_RATE_LIMIT_ENABLED` / `NOTIFICATION_RATE_LIMIT_CAPACITY` /
  `NOTIFICATION_RATE_LIMIT_REFILL_MS` - лимит уведомлений на пользователя: подряд проходит
  `CAPACITY` писем, дальше по одному каждые `REFILL_MS` миллисекунд
- `GRAFANA_ADMIN_USER` / `GRAFANA_ADMIN_PASSWORD` - логин и пароль Grafana в локальном стеке
  (по умолчанию `admin` / `admin`)
- `OTEL_EXPORTER_OTLP_ENDPOINT` - куда сервисы отправляют трейсы по OTLP/HTTP. По умолчанию
  `http://localhost:4318/v1/traces` (локальный запуск), в `docker-compose` — `http://jaeger:4318/v1/traces`
- `OTEL_TRACING_SAMPLING_PROBABILITY` - доля запросов, попадающих в трейсы (0.0–1.0).
  По умолчанию `1.0`: в dev пишутся все трейсы, в проде значение уменьшают
- `JWT_SECRET`, `ADMIN_EMAIL`, `ADMIN_PASSWORD` в кластере приходят из Secret `platform-secrets`,
  который создаётся из `.secrets/dev/platform.env` командой `make inject-secrets` (шаблон —
  `.secrets/dev/platform.env.example`)
- `OAUTH2_ENABLED` / `OAUTH2_SUCCESS_REDIRECT_URI` / `OAUTH2_FAILURE_REDIRECT_URI`,
  `GOOGLE_CLIENT_ID` / `GOOGLE_CLIENT_SECRET` / `GOOGLE_REDIRECT_URI`, `GITHUB_CLIENT_ID` /
  `GITHUB_CLIENT_SECRET` / `GITHUB_REDIRECT_URI` — вход через Google/GitHub (см. раздел
  «Вход через Google и GitHub»). Провайдер включается только при наличии id и secret

## Порталы и инструменты

После запуска через `docker compose up -d` (профиль `dev` дополнительно поднимает pgAdmin,
mongo-express и redis-commander). В Kubernetes адреса те же — кластер публикует те же порты хоста:

| Инструмент | URL | Логин | Пароль |
|------------|-----|-------|--------|
| API Gateway | http://localhost:8080 | - | - |
| **Swagger UI (все сервисы)** | http://localhost:8080/swagger-ui.html | - | - |
| Auth Service | http://localhost:8090 | - | - |
| User Service | http://localhost:8082 | - | - |
| pgAdmin (только compose) | http://localhost:5050 | admin@orderplatform.com | admin |
| mongo-express (только compose) | http://localhost:8087 | admin | admin |
| redis-commander (только compose) | http://localhost:8088 | - | - |
| MailHog (письма notification-service) | http://localhost:8025 | - | - |
| Grafana (метрики и логи) | http://localhost:3000 | admin | admin |
| Prometheus (запросы и алерты) | http://localhost:9090 | - | - |
| Loki (API хранилища логов, только compose) | http://localhost:3100 | - | - |
| Jaeger (трейсы) | http://localhost:16686 | - | - |

### Swagger UI и OpenAPI

Документация есть у каждого сервиса. Единая точка входа — Swagger UI на шлюзе: он перечисляет
документы всех шести сервисов, а переключаться между ними можно в выпадающем списке сверху.

| Сервис | Документ через шлюз | Документ напрямую |
|--------|---------------------|-------------------|
| auth-service | `/api-docs/auth` | `http://localhost:8090/api-docs` |
| user-service | `/api-docs/user` | `http://localhost:8082/v3/api-docs` |
| product-service | `/api-docs/product` | `http://localhost:8089/v3/api-docs` |
| inventory-service | `/api-docs/inventory` | `http://localhost:8083/v3/api-docs` |
| order-service | `/api-docs/order` | `http://localhost:8084/v3/api-docs` |
| notification-service | `/api-docs/notification` | `http://localhost:8085/v3/api-docs` |

Схема `Bearer Authentication` объявлена во всех документах, поэтому в UI есть кнопка
**Authorize**: вставьте access-токен один раз, и он уйдёт со всеми запросами.

Выключить документацию в окружении, где публиковать её не нужно: `SWAGGER_ENABLED=false`.
Шлюз закрывает эти пути вместе с сервисами, и запрос получает `401`, а не `404` из глубины.

## Мониторинг и логи

Стек поднимается вместе с остальным через `docker compose up -d`: Prometheus, Grafana, Loki,
Vector и Jaeger. Отдельный профиль не нужен, потому что без метрик, логов и трейсов отладка
распределённой системы превращается в чтение `docker compose logs`.

### Метрики

Каждый сервис (включая шлюз) собирается с `micrometer-registry-prometheus` и отдаёт метрики по
`/actuator/prometheus`. Prometheus опрашивает их каждые 15 секунд, конфигурация —
`monitoring/prometheus/prometheus.yml`.

Что видно в метриках:

- `http_server_requests_seconds_*` — частота, задержки и коды ответов по каждому эндпоинту;
- `jvm_memory_used_bytes`, `jvm_gc_pause_seconds_*`, `jvm_threads_live_threads` — состояние JVM;
- `up` — отвечает ли сервис на опрос вообще.

### Алерты

Правила лежат в `monitoring/prometheus/alert-rules.yml` и видны на http://localhost:9090/alerts:

| Алерт | Условие |
|-------|---------|
| `ServiceDown` | сервис не отвечает на опрос дольше 2 минут |
| `ServiceFlapping` | состояние опроса менялось больше 4 раз за 15 минут (crash loop) |
| `SlowRequests` | p95 запросов выше 150 мс в течение 5 минут (требование ТЗ) |
| `HighErrorRate` | доля ответов 5xx выше 5% в течение 5 минут |
| `JvmHeapPressure` | занято больше 90% heap дольше 10 минут |
| `NoMetrics` | метрики JVM не приходят 10 минут |

Маршрутизации уведомлений нет: для писем и мессенджеров нужен Alertmanager, в dev-стеке его нет,
поэтому алерты только отображаются в Prometheus.

### Grafana

Дашборд `Order Platform` и datasources (Prometheus + Loki + Jaeger) провижионятся из
`monitoring/grafana`, поэтому они версионируются вместе с кодом, а не живут в контейнере.
На дашборде: состояние сервисов, запросы в секунду, доля 5xx, p95 задержки, занятость heap,
панель логов и ссылки на трейсы. Переменная `Сервис` сверху фильтрует все панели сразу.

### Логи

Vector читает stdout/stderr контейнеров через Docker API (`/var/run/docker.sock`) и отправляет
строки в Loki с метками `service` (имя сервиса из compose) и `container`. Конфигурация —
`monitoring/vector/vector.toml`.

Именно Vector, а не Promtail: Promtail дочитывает файлы логов Docker-демона, а на Docker Desktop
(WSL 2) они лежат внутри виртуальной машины и в контейнер не монтируются — сбор логов молча
возвращал бы пустоту. Vector спрашивает логи у демона через API и одинаково работает на Windows,
macOS и Linux.

Примеры запросов в Grafana → Explore (datasource Loki):

```
{service="order-service"}                      # всё, что пишет order-service
{service=~".+-service"} |= "ERROR"             # ошибки всех сервисов
{service="notification-service"} |= "held back"  # срабатывания лимита уведомлений
```

### Трассировка

Каждый сервис подключён к Micrometer Tracing с мостом OpenTelemetry и отправляет спаны по
OTLP/HTTP в Jaeger (`jaegertracing/all-in-one`, UI — http://localhost:16686).

Что попадает в трейс:

- **входящие HTTP-запросы** — спан на каждый запрос; заголовок `traceparent` от вызывающего
  продолжает его трейс, поэтому запрос через шлюз и работа сервиса лежат в одном трейсе;
- **исходящий вызов order-service → inventory-service** — gRPC: Spring gRPC включает
  наблюдаемость автоматически (Micrometer), контекст уходит в metadata, и резервирование остатка
  видно в том же трейсе, что и создание заказа;
- **исходящий вызов order-service → product-service** — RestTemplate получает
  `ObservationRegistry`, контекст уходит в заголовке;
- **исходящий вызов api-gateway → product-service** — gRPC по тому же механизму Spring gRPC:
  карточка товара, прочитанная шлюзом, остаётся в трейсе исходного запроса;
- **публикация в Kafka** — `spring.kafka.template.observation-enabled: true` (auth-service,
  user-service) и явные `setObservationRegistry` / `setObservationEnabled` в `KafkaConfig`
  order-, inventory- и product-service;
- **чтение из Kafka** — listener-контейнеры order-service и notification-service создают спаны и
  продолжают трейс из заголовков сообщения, у user-service это включает
  `spring.kafka.listener.observation-enabled`.

Настройки лежат в `application.yml` каждого сервиса:

```yaml
management:
  tracing:
    sampling:
      probability: ${OTEL_TRACING_SAMPLING_PROBABILITY:1.0}
  otlp:
    tracing:
      endpoint: ${OTEL_EXPORTER_OTLP_ENDPOINT:http://localhost:4318/v1/traces}
```

Как посмотреть трейс: отправьте запрос через шлюз (`POST /api/orders` и подобное), откройте
Jaeger UI, выберите сервис и нажмите **Find Traces**. В трейсе будут спаны шлюза, order-service,
inventory-service и публикаций в Kafka.

Jaeger не является зависимостью старта: если коллектор недоступен, сервис продолжает работать,
а экспортёр пишет предупреждения в лог. Ссылки на трейсы есть на дашборде Grafana, а в Explore
они открываются через datasource `Jaeger`.

## Базы данных

### PostgreSQL (auth-service)
- **Container**: `postgres`
- **Порт (host)**: `localhost:5432`
- **Порт (container)**: `5432`
- **База**: `orderplatform`
- **Схема**: `auth`
- **Пользователь**: `platform`
- **Пароль**: `dev123`

### PostgreSQL (user-service)
- **Container**: `user-db`
- **Порт (host)**: `localhost:5433`
- **Порт (container)**: `5432`
- **База**: `userdb`
- **Схема**: `user_profile`
- **Пользователь**: `userplatform`
- **Пароль**: `dev123`

### Docker Variables

#### auth-service
```yaml
environment:
  SPRING_PROFILES_ACTIVE: docker
  SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/orderplatform
  SPRING_DATASOURCE_USERNAME: platform
  SPRING_DATASOURCE_PASSWORD: dev123
  SPRING_DATA_REDIS_HOST: redis
  SPRING_DATA_REDIS_PORT: 6379
  SPRING_DATA_REDIS_PASSWORD: dev123
  SPRING_KAFKA_BOOTSTRAP_SERVERS: redpanda:9092
  SPRING_JPA_PROPERTIES_HIBERNATE_DEFAULT_SCHEMA: auth  # ✅ Используется схема auth
  JWT_SECRET: ${JWT_SECRET}
```

#### user-service
```yaml
environment:
  SPRING_PROFILES_ACTIVE: docker
  SPRING_DATASOURCE_URL: jdbc:postgresql://user-db:5432/userdb
  SPRING_DATASOURCE_USERNAME: userplatform
  SPRING_DATASOURCE_PASSWORD: dev123
  SPRING_KAFKA_BOOTSTRAP_SERVERS: redpanda:9092
  JWT_SECRET: ${JWT_SECRET}
```

### Инициализация схем

Отдельный скрипт не нужен: `auth-service` и `user-service` применяют свой `schema.sql` при
старте (`spring.sql.init.mode: always`), а таблицы создаёт Hibernate. Схемы `auth` и
`user_profile` появляются при первом запуске контейнеров.

## Разработка

### Сборка отдельного сервиса

```bash
# Сборка всего проекта
./mvnw clean install

# Сборка конкретного модуля
cd auth-service
./../mvnw clean package
```

### Запуск в IDE

1. Импортируйте проект в IntelliJ IDEA как Maven проект
2. Запустите main класс сервиса (например, `AuthApplication`)
3. Убедитесь, что `SPRING_PROFILES_ACTIVE` установлен в `dev` или `default`

### Локальный запуск через PowerShell

Для локальной разработки и отладки микросервисов запускайте их через Maven:

```powershell
# Запуск всех сервисов
.\run-all-local.ps1

# Ручной запуск одного сервиса
cd auth-service
$env:JWT_SECRET = "devSecretKeyForLocalDevelopmentOnlyDoNotUseInProduction1234567890"
.\..\mvnw.cmd spring-boot:run
```

**Для подробной информации см. [LOCAL_RUN.md](LOCAL_RUN.md)**

## Технологии

- **Backend**: Spring Boot 3.5.16, Spring Cloud 2025.0.3, Spring gRPC 0.12.0, Java 17
- **Database**: PostgreSQL 15, MongoDB 7, Redis 7
- **Messaging**: Kafka (Redpanda 23.3) + Schema Registry, события в формате Avro
- **RPC**: gRPC (protobuf 4.32, gRPC 1.76) на двух участках: order-service → inventory-service
  (остатки) и api-gateway → product-service (карточка товара)
- **Security**: Spring Security 6.5.11, JWT
- **Containerization**: Docker, Docker Compose, Kubernetes (k3d + Helm)
- **Monitoring**: Micrometer и Prometheus, Grafana, Loki, Vector, Jaeger (OpenTelemetry)

### Архитектура

Проект использует **Event-Driven Projection Architecture**:

- **auth-service**: Хранит полную модель пользователя (с паролем) в схеме `auth` базы `orderplatform`
- **user-service**: Хранит проекцию пользователя (без пароля) в схеме `user_profile` базы `userdb`
- **Интеграция**: Через Kafka события `user.created` и `user.updated` в формате Avro
  (схемы — `common-events/src/main/avro/user-*.avsc`, реестр — Schema Registry)

Доставка событий гарантируется **транзакционным outbox**: аккаунт и его событие пишутся
в одной транзакции, а реле (`outbox-spring-boot-starter`) публикует их в Kafka с ретраями
и переводом безнадёжных записей в `<topic>.DLT`. Падение брокера больше не приводит к тому,
что зарегистрированный пользователь остаётся неизвестным user-service.

Детальное описание архитектурных изменений см. в [CHANGES.md](CHANGES.md)

## Жизненный цикл заказа (order-service)

Сценарий закрытия заказа построен на атомарном резервировании остатков и
компенсирующих действиях при сбоях:

```
создание ──reserve──> RESERVED ──pay──> PAID ──ship──> SHIPPED ──complete──> COMPLETED
                          │                │
                          └────cancel──────┴──> CANCELLED
```

Ключевые гарантии:

| Гарантия | Механизм |
|----------|----------|
| Идемпотентность создания | Заголовок `Idempotency-Key`: повторный запрос с тем же ключом → `409 Conflict` |
| Валидация переходов статусов | `OrderStatusTransitions`: недопустимый переход → `400 Bad Request`, терминальные статусы (`COMPLETED`/`CANCELLED`) не меняются |
| Атомарное резервирование | `createOrder` сразу резервирует все позиции; при отказе или сбое inventory-service уже зарезервированные позиции освобождаются (`release`), транзакция откатывается и заказ не создаётся |
| Компенсация при отмене | Отмена заказа в статусе `RESERVED` или `PAID` освобождает зарезервированный товар (best-effort, ошибки логируются); `SHIPPED` отменить нельзя — товар уже ушёл со склада |
| Списание при завершении | Переход `SHIPPED → COMPLETED` списывает резерв (`commit`: единицы уходят и из `quantity`, и из `reserved`); если inventory-service не подтвердил списание, переход отклоняется с `409 Conflict` |
| Устойчивость к сбоям inventory | `reserve` — fail-closed, `release` — best-effort, `commit` — fail-closed |

HTTP-контракт ошибок: `400` — невалидные данные/переход, `404` — заказ не найден,
`409` — дубликат идемпотентного ключа или неподтверждённое списание остатка.

## gRPC между сервисами

gRPC используется на двух участках: остатки (order-service → inventory-service) и карточка товара
(api-gateway → product-service). Контракты лежат в `common-grpc/src/main/proto/` — `inventory.proto`
и `product.proto`, — стабы генерируются один раз на сборке модуля `common-grpc`, и оба конца
зависят от него: переименованное поле — ошибка компиляции, а не `null` из `Map`.

### Остатки: order-service → inventory-service

| Что | Где |
|-----|-----|
| Сервис | `InventoryService` (`Reserve`, `Release`, `Commit`) |
| Сервер | inventory-service, отдельный порт **9095** (`GRPC_SERVER_PORT`) |
| Клиент | order-service, канал `inventory` (`INVENTORY_GRPC_ADDRESS`) |
| Авторизация | заголовок `authorization` в metadata, проверяется `JwtServerInterceptor` |

gRPC-вызов не проходит через servlet-фильтры, поэтому токен не переносится сам: клиентский
`JwtClientInterceptor` копирует `Authorization` текущего HTTP-запроса в metadata, а серверный
`JwtServerInterceptor` валидирует его тем же `JwtService`, что и REST. `reserve` и `release`
требуют `ROLE_ADMIN` или `ROLE_MANAGER` (как и HTTP-эндпоинты), `commit` — любой
аутентифицированный вызов. Вызов без токена получает `UNAUTHENTICATED`, без роли —
`PERMISSION_DENIED`, и резерв не подтверждается: политика fail-closed сохранена.

HTTP-эндпоинты `/api/inventory/reserve|release|commit` остались: ими пользуется административный
API и ручные проверки, а бизнес-правила у обоих транспортов общие — они вызывают один и тот же
`InventoryService`.

Порт 9095 не публикуется наружу в Kubernetes (Service типа `ClusterIP`), в compose он открыт для
отладки. Таймаут вызова — `default-deadline: 5s`: зависший вызов роняет заказ, а не держит
запрос открытым.

### Карточка товара: api-gateway → product-service

`GET /api/products/{id}` обслуживается по gRPC; всё остальное под `/api/products` (список, поиск,
категория, диапазон цен, запись) по-прежнему проксируется в REST product-service.

| Что | Где |
|-----|-----|
| Сервис | `ProductCatalog.GetProduct` |
| Сервер | product-service, отдельный порт **9096** (`GRPC_SERVER_PORT`) |
| Клиент | api-gateway, канал `product` (`PRODUCT_GRPC_ADDRESS`), deadline `3s` |
| Авторизация | заголовок `authorization` в metadata, читается `OptionalJwtServerInterceptor` |

Шлюз остаётся единственной REST-точкой входа: перехват сделан фильтром маршрута
(`GrpcProductGatewayFilterFactory`), а не контроллером, поэтому rate limiter и проверка токена
продолжают работать для карточки товара. Каталог публичный, поэтому `OptionalJwtServerInterceptor`
не отклоняет вызов без токена — он лишь решает, увидит ли вызывающий неопубликованный товар, как и
REST-эндпоинт. Токен, который не удалось проверить, трактуется как отсутствие токена.

Цена в ответе — строка (`"19.99"`), а не `double`: двоичное представление искажает копейки.
Статусы gRPC отображаются в HTTP: `NOT_FOUND` → `404`, `INVALID_ARGUMENT` → `400`,
`UNAVAILABLE`/`DEADLINE_EXCEEDED` → `503`, остальное → `502`; недоступный каталог не выдаётся за
отсутствующий товар, иначе `404` закэшировался бы и страница осталась бы сломанной после
восстановления сервиса.

Порт 9096, как и 9095, не публикуется наружу в Kubernetes; в compose он открыт для отладки.

## Уведомления (notification-service)

Сервис читает `order.created` и `order.status-changed`, сохраняет уведомление в MongoDB и сразу
пытается отправить письмо.

| Гарантия | Механизм |
|----------|----------|
| Запись переживает сбой почты | уведомление коммитится до отправки, а не вместе с ней: неудачная попытка планирует следующую в `NotificationRetryJob` с экспоненциальной задержкой, после `NOTIFICATION_RETRY_MAX_ATTEMPTS` запись остаётся `sent=false` с текстом ошибки |
| Идемпотентность | `eventId` Kafka-записи хранится в уведомлении, поэтому повторная доставка того же события не создаёт второе письмо; недоставленное — отправляется повторно |
| Ограничение частоты | token bucket на пользователя в Redis: `NOTIFICATION_RATE_LIMIT_CAPACITY` писем подряд, затем по одному каждые `NOTIFICATION_RATE_LIMIT_REFILL_MS`. Сообщение сверх лимита не теряется и не считается неудачной попыткой — оно переносится на следующий проход retry-джобы |
| Поведение без Redis | лимитер fail-open: при недоступном Redis письма уходят без ограничения, чтобы сбой кэша не остановил уведомления |

## Вход через Google и GitHub (OAuth2)

Провайдер доказывает, кто звонит, но ничего не знает о платформе. Поэтому вход заканчивается там же,
где обычный: в `auth.users` появляется учётная запись, а браузер получает **свою** пару
access/refresh от `JwtService`. Дальше шлюз и сервисы не отличают такой токен от выданного по паролю.

| Что | Как |
|-----|-----|
| Начало входа | `GET /oauth2/authorization/google` или `/oauth2/authorization/github` (через шлюз, порт 8080) |
| Callback провайдера | `/login/oauth2/code/{provider}` — этот адрес регистрируется в консоли провайдера |
| Включение | провайдер регистрируется только когда заданы и `CLIENT_ID`, и `CLIENT_SECRET`; `OAUTH2_ENABLED=true` без единого провайдера останавливает старт с понятной ошибкой |
| Состояние | `state` и параметры PKCE хранятся в cookie `oauth2_auth_request` (HttpOnly, `SameSite=Lax`, 3 минуты), а не в сессии: сервис остаётся stateless, и `JSESSIONID` в процессе входа не появляется |
| Существующий аккаунт | переиспользуется по email вместе с его ролями; отключённый аккаунт получает отказ |
| Новый аккаунт | создаётся с `ROLE_USER`, случайным BCrypt-хешем пароля и событием `user.created` через outbox |
| Ответ | без `OAUTH2_SUCCESS_REDIRECT_URI` — JSON с парой токенов; с ним — редирект, токены в query |
| Ошибка | фиксированный `oauth2_login_failed` (`401` или редирект), причина пишется в лог, но не в ответ |

Переменные: `OAUTH2_ENABLED`, `OAUTH2_SUCCESS_REDIRECT_URI`, `OAUTH2_FAILURE_REDIRECT_URI`,
`GOOGLE_CLIENT_ID` / `GOOGLE_CLIENT_SECRET` / `GOOGLE_REDIRECT_URI`, `GITHUB_CLIENT_ID` /
`GITHUB_CLIENT_SECRET` / `GITHUB_REDIRECT_URI`. В compose они читаются из `.env`, в кластере —
из Secret `platform-secrets` (см. `.secrets/dev/platform.env.example`). Redirect URI указывает на
шлюз, а не на auth-service: `http://localhost:8080/login/oauth2/code/google`.

Шлюз пропускает `/oauth2/**` и `/login/oauth2/**` без JWT — иначе браузер не смог бы начать вход.

## Статус сервисов

- ✅ auth-service (с полной моделью пользователя в схеме `auth`)
- ✅ api-gateway
- ✅ user-service (с проекцией пользователя в схеме `user_profile`)
- ✅ product-service
- ✅ inventory-service
- ✅ order-service
- ✅ notification-service

### Архитектурные изменения

| Изменение | Статус |
|-----------|--------|
| Разделение БД (auth-service и user-service) | ✅ Завершено |
| Новые схемы: `auth` и `user_profile` | ✅ Завершено |
| Kafka события: `user.created` и `user.updated` | ✅ Завершено |
| Транзакционный outbox с письмами в `<topic>.DLT` | ✅ Завершено |
| Идемпотентное резервирование остатков и компенсации | ✅ Завершено |
| Метрики, логи и трейсы (Prometheus, Loki, Jaeger) | ✅ Завершено |
| Запуск в Kubernetes (k3d + Helm) | ✅ Завершено |

---

## Устранение проблем

### Ошибка: schema "auth" does not exist

**Проблема:**
При выполнении тестов возникала ошибка `ERROR: schema "auth" does not exist` при попытке создать таблицы `auth.users` и `auth.user_roles`.

**Причина:**
Hibernate настроен на создание таблиц в схеме `auth`, но сама схема не была создана до создания таблиц.

**Решение:**
Создан файл `schema-test.sql` в `auth-service/src/test/resources/`:
```sql
-- Инициализация схемы auth для тестов
CREATE SCHEMA IF NOT EXISTS auth;
```

Обновлена конфигурация тестирования в `application-test.yml`:
```yaml
spring:
  datasource:
    initialization-mode: always
    continue-on-error: false
  jpa:
    hibernate:
      ddl-auto: create-drop
```

**Результат:**
Все 13 тестов прошли успешно:
- AuthControllerTest: 2/2 ✅
- UserRepositoryTest: 3/3 ✅
- JwtServiceTest: 4/4 ✅
- AuthenticationServiceTest: 2/2 ✅
- UserServiceTest: 2/2 ✅

---

### Ошибка: JWT token exchange vulnerability (CVE-2026-22732)

**Проблема:**
Refresh endpoint мог принять access token в качестве refresh token, поскольку не было различия в типах токенов.

**Причина:**
Метод `jwtService.isTokenValid()` не проверял тип токена, поэтому access token проходил валидацию как refresh token.

**Решение:**
1. **Обновлен `JwtService`:**
   - Добавлен claim `token_use` ("access" или "refresh") в JWT токены
   - `extractTokenType()` - извлекает тип токена
   - `isAccessToken()` - проверяет, является ли токен access token
   - `isRefreshToken()` - проверяет, является ли токен refresh token
   - `isRefreshTokenValid()` - валидирует только refresh tokens

2. **Обновлен `AuthenticationService.refreshToken()`:**
   - **ПЕРВАЯ** проверка: `jwtService.isRefreshToken(refreshToken)` (выполняется ДО обращения к БД)
   - **ВТОРАЯ** проверка: `jwtService.isRefreshTokenValid(refreshToken)`
   - `RuntimeException` с оригинальным сообщением не перехватывается в блоке `catch`

**Результат:**
- Access token больше не может использоваться для refresh endpoint
- CVE-2026-22732 исправлен
- Все тесты проходят успешно (14/14):
  - AuthenticationControllerTest: 2/2 ✅
  - UserRepositoryTest: 3/3 ✅
  - JwtServiceTest: 4/4 ✅
  - AuthenticationServiceTest: 3/3 ✅ (добавлен тест для проверки запрета access token)
  - UserServiceTest: 2/2 ✅

---

## Лицензия

MIT
