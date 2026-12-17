# AI Decision Memory · 0.2.0

Цифровая память управленческих решений. По каждому решению можно будет восстановить исходные аргументы, проверить ожидания по данным и найти выводы перед следующим выбором.

M1 содержит локальный CLI без модели и независимую проверку на Python. Приёмка на PostgreSQL пройдена (`PASS M1`). См. [статус](STATUS.md), [план MVP](docs/01-project/plan.md) и [журнал M1](docs/07-quality/m1.md).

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

## Документация

- [Правила расчёта](docs/02-business/rules.md) и [пользовательский сценарий](docs/02-business/workflow.md)
- [Архитектура](docs/03-architecture/hld.md) и [модель данных](docs/03-architecture/data.md)
- [API первого сценария](contracts/openapi.yaml) и [схема карточки](contracts/decision.schema.json)
- [ИИ и оценка качества](docs/04-ai/evals.md), [доступ](docs/05-security/access.md)
- [Эксплуатация](docs/06-operations/runbook.md) и [приёмка](docs/07-quality/uat.md)
