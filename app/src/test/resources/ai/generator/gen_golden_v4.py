"""Golden data from the frozen v4 Python (snapshot in scratchpad/v4, hash 0d74e0b3e68b23ca) for the Kotlin tests.
Run: D:/wingman-dev/ai/venv/Scripts/python.exe gen_golden_v4.py [blind2 results file]
(copy the frozen v4 files into ./v4 first: prepass.py, run_testset.py, actions.schema.json, the case and results files)"""
import datetime as dt
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
V4 = HERE / "v4"
OUT = Path(__file__).resolve().parent.parent / "v4"
sys.path.insert(0, str(V4))
import prepass as p  # noqa: E402
import run_testset as r  # noqa: E402
import jsonschema  # noqa: E402

assert "R8" in Path(p.__file__).read_text(encoding="utf-8"), p.__file__
schema = json.loads((V4 / "actions.schema.json").read_text(encoding="utf-8"))
validator = jsonschema.Draft202012Validator(schema)


def load(path):
    return [json.loads(l) for l in Path(path).read_text(encoding="utf-8").splitlines() if l.strip()]


test, blind, blind2 = load(V4 / "testset.jsonl"), load(V4 / "blindset.jsonl"), load(V4 / "blindset2.jsonl")
for c in test + blind + blind2:
    c.setdefault("activeTasks", [])
cases = {c["id"]: c for c in test + blind + blind2}

NOWS = ["2026-10-07T14:30", "2026-10-31T20:00", "2026-12-30T10:00", "2027-02-10T09:00", "2026-10-10T22:40",
        "2026-11-01T08:00", "2026-10-11T07:00", "2028-02-29T12:00"]
PHRASES = (HERE / "phrases_v4.txt").read_text(encoding="utf-8").splitlines()


def resolved(text, now):
    x = p.resolve(text, now)
    return {"dates": [[l, d.isoformat()] for l, d in x.dates], "past": [[l, d.isoformat()] for l, d in x.past],
            "time": x.time, "timeLabel": x.time_label, "recurrence": x.recurrence,
            "start": x.start.isoformat() if x.start else None, "vague": x.vague, "leadDays": x.lead_days}


def text_row(text, now_s):
    now = dt.datetime.fromisoformat(now_s)
    row = {"input": text, "now": now_s}
    try:
        row.update(hints=p.hints(text, now), resolved=resolved(text, now), norm=p.norm(text), tokens=p._tokens(text),
                   parts=p.parts(text), segments=p.segments(text))
    except Exception as e:
        row["crash"] = f"{type(e).__name__}: {e}"
    return row


text_rows = [text_row(c["input"], c["now"]) for c in test + blind + blind2]
text_rows += [text_row(ph, n) for n in NOWS for ph in PHRASES if ph.strip()]

titles = sorted({t["title"] for c in test + blind + blind2 for t in c["activeTasks"]})
token_rows = [{"title": t, "tokens": p._tokens(t)} for t in titles]
cand_rows = []
for c in test + blind + blind2:
    for s in [c["input"]] + p.parts(c["input"]) + p.segments(c["input"]):
        cand_rows.append({"case": c["id"], "text": s, "ids": [x["id"] for x in p.candidates(s, c["activeTasks"])]})
ratio_rows = [{"a": a, "b": b, "ratio": __import__("difflib").SequenceMatcher(None, a, b).ratio()}
              for a, b in [("rnt", "rent"), ("bil", "bill"), ("payed", "paid"), ("elec", "electricity"),
                           ("recharj", "recharge"), ("abcd", "bcda"), ("aaab", "abaa"), ("mummy", "mom")]]


def interpret(case, text, raw, timeout=False):
    obj, perr = r.normalize(raw)
    if timeout:
        obj, perr = None, "timeout"
    row = {"normalized": obj if perr is None else None, "normError": perr}
    if perr:
        row.update(errors=[perr], warnings=[], actions=None, notes=[], guardErrors=[])
        return row
    errs, warns = r.validate(obj, case, validator)
    row.update(errors=errs, warnings=warns)
    if errs:
        row.update(actions=None, notes=[], guardErrors=[])
        return row
    now = dt.datetime.fromisoformat(case["now"])
    acts, notes, gerrs = p.guard(json.loads(json.dumps(obj["actions"])), text, case["activeTasks"], now, fill=True)
    row.update(actions=acts, notes=notes, guardErrors=gerrs)
    return row


SYN = [json.loads(l) for l in (HERE / "syn_raws.txt").read_text(encoding="utf-8").splitlines() if l.strip()]
SYN_GUARD = [json.loads(l) for l in (HERE / "syn_guard_v4.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]

interp_rows, mismatch = [], []
results = {"testset": load(V4 / "results-20261008-014142-v4-dev-testset.jsonl"),
           "blind": load(V4 / "results-20261008-014143-v4-dev-blind.jsonl")}
if len(sys.argv) > 1:
    results["blind2"] = load(sys.argv[1])
for set_name, rows in results.items():
    for res in rows:
        case = cases[res["id"]]
        for k, att in enumerate(res["attempts"]):
            row = {"set": set_name, "case": res["id"], "attempt": k, "input": case["input"], "raw": att["raw"],
                   "timeout": bool(att.get("timeout"))}
            row.update(interpret(case, case["input"], att["raw"], bool(att.get("timeout"))))
            interp_rows.append(row)
        last = res["attempts"][-1]
        x = interpret(case, case["input"], last["raw"], bool(last.get("timeout")))
        obj = {"actions": x["actions"]} if x["actions"] is not None else None
        sc = r.score(case, obj, x["errors"] if x["actions"] is None else x["guardErrors"])
        if sc["outcome"] != res["outcome"]:
            mismatch.append((set_name, res["id"], res["outcome"], sc["outcome"]))
for raw in SYN:
    case = cases["c01"]
    row = {"set": "syn", "case": "c01", "attempt": 0, "input": case["input"], "raw": raw, "timeout": False}
    try:
        row.update(interpret(case, case["input"], raw))
    except Exception as e:
        row["crash"] = f"{type(e).__name__}: {e}"
    interp_rows.append(row)
for g in SYN_GUARD:
    case = cases[g["case"]]
    row = {"set": "guard", "case": g["case"], "attempt": 0, "input": g["input"], "raw": g["raw"], "timeout": False}
    try:
        row.update(interpret(case, g["input"], g["raw"]))
    except Exception as e:
        row["crash"] = f"{type(e).__name__}: {e}"
    interp_rows.append(row)

OUT.mkdir(parents=True, exist_ok=True)


def dump(name, rows):
    with (OUT / name).open("w", encoding="utf-8", newline="\n") as f:
        for x in rows:
            f.write(json.dumps(x, ensure_ascii=False) + "\n")


dump("golden-text.jsonl", text_rows)
dump("golden-tokens.jsonl", token_rows)
dump("golden-candidates.jsonl", cand_rows)
dump("golden-ratio.jsonl", ratio_rows)
dump("golden-interpret.jsonl", interp_rows)
print("text", len(text_rows), "tokens", len(token_rows), "candidates", len(cand_rows), "interpret", len(interp_rows))
print("text crashes", [(x["input"], x["crash"]) for x in text_rows if "crash" in x])
print("interpret crashes", [(x["raw"][:50], x["crash"]) for x in interp_rows if "crash" in x])
print("recorded-outcome mismatches:", mismatch)
