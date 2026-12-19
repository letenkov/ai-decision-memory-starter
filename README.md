# AI Decision Memory · 0.5.0

Цифровая память управленческих решений. По каждому решению можно будет восстановить исходные аргументы, проверить ожидания по данным и найти выводы перед следующим выбором.

M1 содержит локальный CLI без модели и независимую проверку на Python. M2 добавляет REST API и frontend на React и TypeScript. M3 добавляет извлечение черновика, ретроспективу и поиск похожих решений через режимы manual/local/openai/ollama. См. [статус](STATUS.md), [план MVP](docs/01-project/plan.md) и [оценку ИИ](docs/04-ai/evals.md).

## Проверка за минуту

Из корня распакованного проекта выполните на Python 3.9+ без установки зависимостей

```sh
python3 scripts/verify_fixtures.py
```

Ожидайте 8 успешных проверок. См. [протокол](fixtures/meeting-minutes/001.md), [карточку](fixtures/decisions/001.json), [измерения](fixtures/observations.csv) и [эталоны](fixtures/expected.csv). Все данные вымышлены.

## Автоматическая проверка M1–M3

Нужны JDK 21, Node.js 24+, npm, Bash, Python 3.9+, Docker с Compose v2+,
OpenSSL, curl, unzip и shasum. Первый запуск загружает зависимости и образ PostgreSQL.

```sh
backend/mvnw test             # модульные тесты, PostgreSQL пропускается
scripts/verify_m1.sh         # эталоны, миграции, JUnit и оценка имитации
scripts/verify_m3.sh         # M1 + frontend + HTTP-smoke local/manual через Vite
```

Скрипты создают отдельные проекты Compose со случайными паролями и портами.
Критерий полного успеха — `PASS M1` и `PASS M3`. Временные стенды и процессы
удаляются при выходе. Текущий результат: 50 JUnit-тестов, precision/recall/цитаты
16/16, ретроспектива 4/4, Recall@5 PostgreSQL 2/5 и локального semantic-поиска 5/5.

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

После шагов ручной демонстрации задайте токены, выберите локальную имитацию
и запустите сервер:

```sh
export DM_AI_PROVIDER=local
export DM_TOKENS='demo-analyst:demo:analyst:analyst;demo-owner:demo:Руководитель закупок:owner'
cd backend
java -jar target/memory.jar api
```

Провайдер выбирается при запуске API. По умолчанию задан `manual`: запросы
извлечения и ретроспективы возвращают 503 `AI_DISABLED`, а ручная JSON-форма
и остальные функции доступны. Режим `local` работает без обращения к сети и
предназначен для синтетических примеров. Для реального OpenAI-запроса перед
запуском задайте `DM_AI_PROVIDER=openai`, `DM_AI_API_KEY` и `DM_AI_MODEL`.

### Ollama и Qwen3.8

Установленная на этом компьютере Ollama позволяет запустить `qwen3.8:27b`
локально; PostgreSQL продолжает работать в Docker. Перед запуском API из
каталога `backend` выполните:

```sh
ollama pull qwen3.8:27b
export DM_AI_PROVIDER=ollama
export DM_AI_MODEL=qwen3.8:27b
export DM_AI_BASE_URL=http://127.0.0.1:11434
java -jar target/memory.jar api
```

Приложение автоматически добавляет `/v1` к `DM_AI_BASE_URL`, если его нет;
можно также передать адрес уже с `/v1`. API-ключ Ollama не требуется. Для повторения
оценки на синтетической разметке выполните из `backend`
`java -jar target/memory.jar eval-ai ollama`. Результаты: [оценка ИИ](docs/04-ai/evals.md).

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
`demo-owner` или `demo-analyst`. Vite проксирует `/api` на `127.0.0.1:8080`;
другой адрес задаётся переменной `DM_API_TARGET` при запуске Vite.
Экраны: реестр с фильтрами по владельцу и сроку, карточка с цитатой,
утверждением, проверкой план-факт, ретроспективой и историей, календарь
с просроченными проверками, поиск по утверждённым урокам, новый черновик
с извлечением утверждений и ручной JSON-формой, похожие решения со сравнением
PostgreSQL и semantic-поиска. Сборка: `npm run build`.

## Документация

- [Правила расчёта](docs/02-business/rules.md) и [пользовательский сценарий](docs/02-business/workflow.md)
- [Архитектура](docs/03-architecture/hld.md) и [модель данных](docs/03-architecture/data.md)
- [API первого сценария](contracts/openapi.yaml) и [схема карточки](contracts/decision.schema.json)
- [ИИ и оценка качества](docs/04-ai/evals.md), [доступ](docs/05-security/access.md)
- [Эксплуатация](docs/06-operations/runbook.md) и [приёмка](docs/07-quality/uat.md)
