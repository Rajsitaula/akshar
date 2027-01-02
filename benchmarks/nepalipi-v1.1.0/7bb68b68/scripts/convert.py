#!/usr/bin/env python3
"""convert.py inputs <benchmark dir> <out dir>   only the Roman text goes to the engine, never a reference
convert.py outputs <mode dir>                  engine rows to the files the benchmark scores"""
import json, sys
from pathlib import Path
a = Path(sys.argv[2])
if sys.argv[1] == 'inputs':
    out = Path(sys.argv[3]); load = lambda n: json.loads((a / 'data' / n).read_text(encoding='utf-8'))
    (out / 'words.tsv').write_text(''.join(f"{c['id']}\t{c['roman']}\n" for c in load('word-cases.json')['cases']), encoding='utf-8')
    (out / 'tokens.tsv').write_text(''.join(f'{t}\t{t}\n' for t in load('sentence-cases.json')['tokens']), encoding='utf-8')
else:
    rows = lambda n: {r['id']: r['predictions'] for r in map(json.loads, (a / n).open(encoding='utf-8'))}
    (a / 'predictions.json').write_text(json.dumps(rows('words.jsonl'), ensure_ascii=False), encoding='utf-8')
    tokens = {k: {'candidates': v[:5]} for k, v in rows('tokens.jsonl').items()}
    (a / 'token-predictions.json').write_text(json.dumps(tokens, ensure_ascii=False), encoding='utf-8')
