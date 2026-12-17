"""Small executable reference for BR04–06 and T01 savings. Python 3.9+, no dependencies."""
import csv
import json
from decimal import Decimal, InvalidOperation
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / 'fixtures'


def read_csv(name):
    with (ROOT / name).open(encoding='utf-8', newline='') as stream:
        return list(csv.DictReader(stream))


def evaluate(metric, rows):
    matches = [r for r in rows if r['code'] == metric['code']]
    if len(matches) != 1:
        return 'UNKNOWN'
    row = matches[0]
    unit = metric['unit']
    if unit != row['unit'] or not row['source'].strip():
        return 'UNKNOWN'
    try:
        value = Decimal(row['value'])
    except InvalidOperation:
        return 'UNKNOWN'
    if not value.is_finite() or value < 0:
        return 'UNKNOWN'
    if unit == 'PCT' and value > 100:
        return 'UNKNOWN'
    if unit == 'COUNT' and value != value.to_integral_value():
        return 'UNKNOWN'
    target = Decimal(metric['target'])
    ok = {'LTE': value <= target, 'GTE': value >= target}[metric['op']]
    return 'MET' if ok else 'MISSED'


def main():
    card = json.loads((ROOT / 'decisions/001.json').read_text(encoding='utf-8'))
    if card['quote'] not in (ROOT / card['source']).read_text(encoding='utf-8'):
        raise ValueError('Missing source quote')
    rows = read_csv('observations.csv')
    expected = read_csv('expected.csv')
    cases = {f'T{i:02}' for i in range(1, 9)}
    if len(expected) != 8 or any({r['case'] for r in data} != cases for data in (expected, rows)):
        raise ValueError('Test set mismatch')
    for row in rows:
        if (row['decisionId'], int(row['version']), row['period']) != (card['id'], card['version'], card['period']):
            raise ValueError(row)
        if row['code'] not in {m['code'] for m in card['metrics']}:
            raise ValueError(row)
    for oracle in expected:
        case = oracle['case']
        batch = [r for r in rows if r['case'] == case]
        result = {m['code']: evaluate(m, batch) for m in card['metrics']}
        states = set(result.values())
        status = 'INCOMPLETE' if 'UNKNOWN' in states else next(iter(states)) if len(states) == 1 else 'PARTIAL'
        if dict(result, status=status, case=case) != oracle:
            raise ValueError((case, result, status, oracle))
        print(case, status, result)
        if case == 'T01':
            base = Decimal(next(m['baseline'] for m in card['metrics'] if m['code'] == 'cost'))
            actual = Decimal(next(r['value'] for r in batch if r['code'] == 'cost'))
            saving = (base - actual) * 100 / base
            if saving != 12:
                raise ValueError(saving)
            print(f'Saving: {saving:.2f}%')
    print('PASS: 8/8')


if __name__ == '__main__':
    main()
