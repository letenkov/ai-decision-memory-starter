import { useEffect, useState } from 'react';
import { api, getToken, setToken } from './api';
import type { AuditEvent, CalendarItem, Decision, LessonMatch, RegistryItem, Review } from './api';

type View = 'registry' | 'calendar' | 'lessons';

export default function App() {
  const [view, setView] = useState<View>('registry');
  const [token, setTokenInput] = useState(getToken());
  const [selected, setSelected] = useState<string | null>(null);
  const [error, setError] = useState('');

  function open(id: string) {
    setSelected(id);
    setView('registry');
    setError('');
  }

  return (
    <main>
      <h1>Память решений</h1>
      <section className="bar">
        <input
          placeholder="Токен доступа"
          value={token}
          onChange={(event) => setTokenInput(event.target.value)}
          size={40}
        />
        <button onClick={() => { setToken(token); setError(''); }}>Сохранить токен</button>
        {(['registry', 'calendar', 'lessons'] as View[]).map((name) => (
          <button key={name} className={view === name ? 'active' : ''} onClick={() => setView(name)}>
            {{ registry: 'Реестр', calendar: 'Календарь', lessons: 'Уроки' }[name]}
          </button>
        ))}
      </section>
      {error && <p className="error">{error}</p>}
      {view === 'registry' && <Registry onOpen={open} onError={setError} />}
      {view === 'calendar' && <Calendar onError={setError} />}
      {view === 'lessons' && <Lessons onOpen={open} onError={setError} />}
      {selected && view === 'registry' && (
        <DecisionCard key={selected} id={selected} onError={setError} />
      )}
    </main>
  );
}

function Registry({ onOpen, onError }: { onOpen: (id: string) => void; onError: (m: string) => void }) {
  const [owner, setOwner] = useState('');
  const [dueBefore, setDueBefore] = useState('');
  const [items, setItems] = useState<RegistryItem[]>([]);

  async function load() {
    onError('');
    const params = new URLSearchParams();
    if (owner) params.set('owner', owner);
    if (dueBefore) params.set('dueBefore', dueBefore);
    try {
      setItems(await api.registry(params.size ? `?${params}` : ''));
    } catch (e) {
      onError((e as Error).message);
    }
  }

  useEffect(() => { void load(); }, []);

  return (
    <section>
      <h2>Реестр решений</h2>
      <div className="bar">
        <input placeholder="Владелец" value={owner} onChange={(e) => setOwner(e.target.value)} />
        <label>Проверка до <input type="date" value={dueBefore} onChange={(e) => setDueBefore(e.target.value)} /></label>
        <button onClick={() => void load()}>Обновить</button>
      </div>
      {items.length === 0 ? (
        <p>Ничего не найдено. Снимите фильтры и повторите.</p>
      ) : (
        <table>
          <thead><tr><th>ID</th><th>Версия</th><th>Выбор</th><th>Проверка</th><th>Утверждено</th></tr></thead>
          <tbody>
            {items.map((item) => (
              <tr key={item.id} onClick={() => onOpen(item.id)} className="link">
                <td>{item.id}</td><td>{item.version}</td><td>{item.choice}</td>
                <td>{item.reviewOn}</td><td>{item.approved ? 'да' : 'черновик'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function Calendar({ onError }: { onError: (m: string) => void }) {
  const [on, setOn] = useState('2026-08-05');
  const [items, setItems] = useState<CalendarItem[]>([]);

  async function load() {
    onError('');
    try {
      setItems(await api.calendar(on));
    } catch (e) {
      onError((e as Error).message);
    }
  }

  useEffect(() => { void load(); }, []);

  return (
    <section>
      <h2>Календарь проверок</h2>
      <div className="bar">
        <label>На дату <input type="date" value={on} onChange={(e) => setOn(e.target.value)} /></label>
        <button onClick={() => void load()}>Обновить</button>
      </div>
      <table>
        <thead><tr><th>ID</th><th>Версия</th><th>Дата проверки</th><th>Статус</th></tr></thead>
        <tbody>
          {items.map((item) => (
            <tr key={`${item.id}-${item.version}`} className={item.overdue ? 'overdue' : ''}>
              <td>{item.id}</td><td>{item.version}</td><td>{item.reviewOn}</td>
              <td>{item.overdue ? 'просрочено' : 'предстоит'}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {items.length === 0 && <p>Проверок нет.</p>}
    </section>
  );
}

function Lessons({ onOpen, onError }: { onOpen: (id: string) => void; onError: (m: string) => void }) {
  const [q, setQ] = useState('');
  const [items, setItems] = useState<LessonMatch[]>([]);
  const [searched, setSearched] = useState(false);

  async function find() {
    onError('');
    try {
      setItems(await api.search(q));
      setSearched(true);
    } catch (e) {
      onError((e as Error).message);
    }
  }

  return (
    <section>
      <h2>Поиск по урокам</h2>
      <div className="bar">
        <input placeholder="Например: поддержка" value={q} onChange={(e) => setQ(e.target.value)} size={30} />
        <button onClick={() => void find()}>Найти</button>
      </div>
      {searched && items.length === 0 && <p>Ничего не найдено. Попробуйте другой запрос.</p>}
      {items.map((item) => (
        <article key={item.id} className="card">
          <p>{item.text}</p>
          <p className="meta">
            {item.decisionId} · ревизия {item.reviewId.slice(0, 8)} · {item.approvedBy} · {item.approvedAt.slice(0, 10)}
            {' '}<button onClick={() => onOpen(item.decisionId)}>Открыть решение</button>
          </p>
        </article>
      ))}
    </section>
  );
}

function DecisionCard({ id, onError }: { id: string; onError: (m: string) => void }) {
  const [card, setCard] = useState<Decision | null>(null);
  const [events, setEvents] = useState<AuditEvent[]>([]);
  const [rows, setRows] = useState<{ code: string; unit: string; value: string; source: string }[]>([]);
  const [period, setPeriod] = useState('');
  const [review, setReview] = useState<Review | null>(null);
  const [lesson, setLesson] = useState('');
  const [reviewId, setReviewId] = useState('');

  async function load() {
    onError('');
    try {
      const decision = await api.decision(id);
      setCard(decision);
      setPeriod(decision.period);
      setRows(decision.metrics.map((m) => ({ code: m.code, unit: m.unit, value: '', source: '' })));
      setEvents(await api.audit(id));
    } catch (e) {
      onError((e as Error).message);
    }
  }

  useEffect(() => { void load(); }, [id]);

  async function approve() {
    if (!card) return;
    onError('');
    try {
      await api.approve(id, card.version, crypto.randomUUID());
      await load();
    } catch (e) {
      onError((e as Error).message);
    }
  }

  async function calculate() {
    if (!card) return;
    onError('');
    try {
      const result = await api.review(id, { version: card.version, period, rows }, crypto.randomUUID());
      setReview(result);
      setReviewId(result.reviewId);
      setEvents(await api.audit(id));
    } catch (e) {
      onError((e as Error).message);
    }
  }

  async function publish() {
    onError('');
    try {
      await api.publish(id, reviewId, lesson, crypto.randomUUID());
      setLesson('');
      setEvents(await api.audit(id));
    } catch (e) {
      onError((e as Error).message);
    }
  }

  if (!card) return null;
  const approved = events.some((event) => event.action === 'approve');

  return (
    <section className="card">
      <h2>{card.id} · версия {card.version} {approved ? '· утверждена' : '· черновик'}</h2>
      <p><strong>{card.choice}</strong> — {card.reason}</p>
      <p className="meta">Владелец: {card.owner} · период {card.period} · проверка {card.reviewOn}</p>
      <blockquote>{card.quote} <span className="meta">({card.source})</span></blockquote>
      <h3>Альтернативы и гипотезы</h3>
      <ul>
        {card.alternatives.map((a) => <li key={a.option}>{a.option}: {a.rejection}</li>)}
        {card.assumptions.map((a) => <li key={a.metric}>{a.statement} ({a.metric})</li>)}
      </ul>
      <button onClick={() => void approve()}>Утвердить версию {card.version}</button>
      <h3>Проверка ожиданий</h3>
      <label>Период <input value={period} onChange={(e) => setPeriod(e.target.value)} size={7} /></label>
      <table>
        <thead><tr><th>Метрика</th><th>Единица</th><th>Значение</th><th>Источник</th></tr></thead>
        <tbody>
          {rows.map((row, index) => (
            <tr key={row.code}>
              <td>{row.code}</td>
              <td><input value={row.unit} size={6} onChange={(e) => {
                const next = [...rows]; next[index] = { ...row, unit: e.target.value }; setRows(next);
              }} /></td>
              <td><input value={row.value} size={12} onChange={(e) => {
                const next = [...rows]; next[index] = { ...row, value: e.target.value }; setRows(next);
              }} /></td>
              <td><input value={row.source} size={24} onChange={(e) => {
                const next = [...rows]; next[index] = { ...row, source: e.target.value }; setRows(next);
              }} /></td>
            </tr>
          ))}
        </tbody>
      </table>
      <button onClick={() => void calculate()}>Рассчитать</button>
      {review && (
        <>
          <h3>Итог: {review.status} <span className="meta">правила {review.rule}</span></h3>
          <table>
            <thead><tr><th>Метрика</th><th>Статус</th><th>Причина</th><th>Факт</th><th>Экономия</th><th>Строки</th></tr></thead>
            <tbody>
              {review.results.map((r) => (
                <tr key={r.code}>
                  <td>{r.code}</td><td>{r.status}</td><td>{r.error ?? ''}</td>
                  <td>{r.actual ?? ''}</td><td>{r.savingPercent ?? ''}</td><td>{r.lines.join(', ')}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="meta">Гипотезы: {review.assumptions.map((a) => `${a.metric} — ${a.status}`).join('; ')}</p>
        </>
      )}
      <h3>Опубликовать урок</h3>
      <div className="bar">
        <input placeholder="reviewId" value={reviewId} onChange={(e) => setReviewId(e.target.value)} size={38} />
        <input placeholder="Текст урока" value={lesson} onChange={(e) => setLesson(e.target.value)} size={50} />
        <button onClick={() => void publish()}>Опубликовать</button>
      </div>
      <h3>История</h3>
      <ul>
        {events.map((event, index) => (
          <li key={index}>{event.at.slice(0, 19).replace('T', ' ')} · {event.actor} · {event.action} · v{event.version}</li>
        ))}
      </ul>
    </section>
  );
}
