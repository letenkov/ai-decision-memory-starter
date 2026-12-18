# Хранение

Все ключи и связи включают tenant_id. Время операций хранится в UTC. Контрольный месяц хранится как первое число месяца. Для десятичных значений использовать NUMERIC.

| Таблица | Ключ внутри организации | Данные |
|---|---|---|
| decisions | id | owner_id, current_version |
| decision_versions | decision_id, version | snapshot JSONB, source_id, approved_by, approved_at, reason_for_change |
| evidence | id | body, sha256, created_at |
| batches | id | decision_id, version, period, input_hash |
| observations | batch_id, line_no | code, unit, raw_value, source, validation_error |
| reviews | id | batch_id, rule_version, results JSONB, status, created_at |
| lessons | id | review_id, text, approved_by, approved_at |
| audit_events | id | actor_id, action, entity_id, version, timestamp |
| requests | actor_id, operation, key | body_hash, response |
| ai_runs | id | operation, subject_id, provider, model, prompt_version, latency_ms, input_tokens, output_tokens, created_at |

Снимок хранит альтернативы, гипотезы и определения метрик из JSON Schema. Индексировать срок проверки и владельца. Связать batches с составным ключом версии. Для reviews уникальна пара batch_id и rule_version внутри организации. Дубли измерений сохранять по номерам строк для диагностики. Запретить UPDATE и DELETE утверждённых снимков и событий аудита для прикладной роли. Фиксировать изменение состояния и аудит одной транзакцией.
