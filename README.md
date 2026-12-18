# AI Decision Memory · 0.4.0

Цифровая память управленческих решений. По каждому решению можно будет восстановить исходные аргументы, проверить ожидания по данным и найти выводы перед следующим выбором.

M1 содержит локальный CLI без модели и независимую проверку на Python. Приёмка на PostgreSQL пройдена (`PASS M1`). M2 добавляет REST API с серверным контролем ролей, операции реестра, календаря, аудита и поиска, а также frontend на React и TypeScript. См. [статус](STATUS.md), [план MVP](docs/01-project/plan.md) и [журнал M1](docs/07-quality/m1.md).

## Проверка за минуту

Из корня распакованного проекта выполните на Python 3.9+ без установки зависимостей

```sh
python3 scripts/verify_fixtures.py
```

Ожидайте 8 успешных проверок. См. [протокол](fixtures/meeting-minutes/001.md), [карточку](fixtures/decisions/001.json), [измерения](fixtures/observations.csv) и [эталоны](fixtures/expected.csv). Все данные вымышлены.

## Проверка M1

Нужны JDK 21, Bash, Python 3.9+, Docker с Compose v2+, OpenSSL, curl,
unzip и shasum. Первый запуск загружает Maven, зависимости и образ PostgreSQL.

```sh
backend/mvnw test             # модульные тесты, PostgreSQL пропускается
scripts/verify_m1.sh         # полный сценарий в отдельном проекте Compose
```

Скрипт генерирует пароли, запрашивает свободный порт, дважды запускает
Flyway, проверяет интеграцию и сверяет ответы CLI с эталонами.
Критерий успеха — строка `PASS M1`. При выходе скрипт удаляет только свой стенд.

## Ручная демонстрация

В корне создайте локальный `.env` по образцу [.env.example](.env.example).
Задайте три разных случайных пароля, например через `openssl rand -hex 24`.
Используйте только свой файл с переменными в синтаксисе shell.

```sh
set -a
. ./.env
set +a
docker compose up -d --wait
cd backend
./mvnw package
java -jar target/memory.jar migrate
unset DM_ADMIN_PASSWORD DM_MIGRATOR_PASSWORD
java -jar target/memory.jar import-demo draft-1
java -jar target/memory.jar approve DM-2026-001 1 approval-1
java -jar target/memory.jar review-demo T01 check-1
```

Последний аргумент каждой команды записи — ключ запроса. Для повтора
используйте тот же ключ, для другого набора T02…08 выберите новый.
В `approve` число после ID задаёт ожидаемую версию. В T01 ожидаются
PARTIAL и экономия 12,00%. Остановка из корня через `docker compose stop`
сохраняет данные. Роли создаются только при первом запуске пустой БД.

## Локальный API

После шагов ручной демонстрации задайте токены и запустите сервер:

```sh
export DM_TOKENS='demo-analyst:demo:analyst:analyst;demo-owner:demo:Руководитель закупок:owner'
cd backend
java -jar target/memory.jar api
```

Формат `DM_TOKENS` — записи `token:tenant:actor:role` через `;`.
Роли: analyst регистрирует источники, карточки и проверки, owner утверждает
свою версию и публикует уроки, auditor только читает. Сервер слушает
`127.0.0.1:8080` (переопределяется `DM_API_HOST` и `DM_API_PORT`).
Каждый POST требует заголовок `Idempotency-Key`.

```sh
curl -s http://127.0.0.1:8080/api/v1/decisions/DM-2026-001 \
  -H 'Authorization: Bearer demo-owner'
curl -s -X POST http://127.0.0.1:8080/api/v1/decisions/DM-2026-001/reviews \
  -H 'Authorization: Bearer demo-analyst' \
  -H 'Idempotency-Key: review-1' -H 'Content-Type: application/json' \
  -d '{"version":1,"period":"2026-07","rows":[{"code":"cost","unit":"RUB","value":"880000","source":"report-1-cost"}]}'
```

Ошибки отдельных наблюдений не отклоняют запрос, а возвращаются в расчёте
как UNKNOWN с причиной (см. [решение M2](docs/01-project/decisions.md)).

## Frontend

Нужны Node.js и npm. После запуска API из корня:

```sh
cd frontend
npm ci
npm run dev
```

Откройте http://127.0.0.1:5173 и введите токен из `DM_TOKENS`, например
`demo-owner` или `demo-analyst`. Vite проксирует `/api` на `127.0.0.1:8080`.
Экраны: реестр с фильтрами по владельцу и сроку, карточка с цитатой,
утверждением, проверкой план-факт и историей, календарь с просроченными
проверками, поиск по утверждённым урокам. Сборка: `npm run build`.

## Документация

- [Правила расчёта](docs/02-business/rules.md) и [пользовательский сценарий](docs/02-business/workflow.md)
- [Архитектура](docs/03-architecture/hld.md) и [модель данных](docs/03-architecture/data.md)
- [API первого сценария](contracts/openapi.yaml) и [схема карточки](contracts/decision.schema.json)
- [ИИ и оценка качества](docs/04-ai/evals.md), [доступ](docs/05-security/access.md)
- [Эксплуатация](docs/06-operations/runbook.md) и [приёмка](docs/07-quality/uat.md)
