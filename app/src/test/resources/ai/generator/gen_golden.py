"""Golden data from the frozen Python pipeline for the Kotlin parity tests (M4a).
Run: D:/wingman-dev/ai/venv/Scripts/python.exe gen_golden.py v2/results-20261008-005853-blind.jsonl
(copy the frozen v2 files into ./v2 first: prepass.py, run_testset.py, prompt.md, actions.schema.json, the case and results files)
Writes into app/src/test/resources/ai/. Read-only on D:/wingman-dev/ai."""
import datetime as dt
import json
import sys
from pathlib import Path

AI = Path(__file__).resolve().parent / "v2"  # the frozen v2 Python files (prepass.py = prepass_v2.py)
OUT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(AI))
import prepass  # noqa: E402
import run_testset as r  # noqa: E402
import jsonschema  # noqa: E402

blind_results = Path(sys.argv[1])
schema = json.loads((AI / "actions.schema.json").read_text(encoding="utf-8"))
validator = jsonschema.Draft202012Validator(schema)
system, user_tpl, version = r.load_prompt(AI / "prompt.md")
assert version == "v2"


def load(p):
    return [json.loads(l) for l in Path(p).read_text(encoding="utf-8").splitlines() if l.strip()]


test = load(AI / "testset.jsonl")
blind = load(AI / "blindset.jsonl")
for c in test + blind:
    c.setdefault("activeTasks", [])
cases = {c["id"]: c for c in test + blind}

# ---- hints: every input, plus synthetic phrases on several clocks
NOWS = ["2026-10-07T14:30", "2026-10-31T20:00", "2026-12-30T10:00", "2027-02-10T09:00", "2026-10-10T22:40",
        "2026-11-01T08:00", "2028-02-29T12:00"]
PHRASES = """remind me tomorrow
call mom today
tonight take out the trash
aaj dawai leni hai
kal doctor ke paas jana
kal bill bhar diya
kal maine payment kiya tha
parso party hai
day after tomorrow dentist
tomorow meeting
tmrw at 5 pm gym
meeting on monday
tue standup
wednesday wala kaam
wednesdy laundry
thursday at 10
thurs gym
thrusday call
thu dinner
friday movie
satrday cleaning
saturdy cleaning
saturday shopping
sun brunch
sunday 9 am church
in 3 days renew
in 1 day
5 din baad bill
10 din mein exam
the 20th rent
pay rent on the 1st
20 tarikh ko bijli bill
agle mahine ki 5 tarikh
next month on the 3rd
on the 31st
end of month report
month end closing
mahine ke end tak
last day of this month
15 november wedding
15th nov wedding
nov 15 2027 renewal
november 15th meeting
on 3 march
mar 3
march 3rd
30 feb something
31 sep something
1 jan party
15/01/2027 visa
5/6/2027 interview
maybe tomorrow
decide by friday
5 pm call
5:30pm call
5:30 pm call
10 am meeting
12 am alarm
12 pm lunch
13 pm weird
5 baje
subah 8 baje yoga
raat 10 baje dawai
shaam 7 baje walk
dopahar 2 baje lunch
at 3 call
at 10 call
at 3 days
at 5th
at 11:45
morning walk
afternoon nap
evening tea
night shift
sham ko chai
every day 8 am vitamin
everyday water plants
daily standup at 10
roz subah yoga
har din exercise
rozana padhai
last day of every month rent
har mahine ka last din bill
har mahine ki aakhri date
every year on 12 august birthday
every year on august 12 anniversary
every year on the 3rd december
every year on 29 feb leap
10th of every month sip
5th of each month
every month on the 5th
every month on 15
har mahine 7 tarikh
har mahine ki 7 tarikh rent
har mahine ke 25 ko salary
every monday and thursday gym
every tue, thu and sat badminton
each friday review
every weekday standup
every sunday at 9 am church
har saturday cleaning
daily at 6 pm walk
remind me 2 days before
pay emi on 5th evry month
every 2nd and 4th saturday
call at 7
at 8 tonight
kal subah 6 baje
kal shaam
parso raat 9 baje
aaj raat
friday evening
next friday
monday ko 11 baje
""".strip().splitlines()

hint_rows = []
for c in test + blind:
    now = dt.datetime.fromisoformat(c["now"])
    hint_rows.append({"input": c["input"], "now": c["now"], "hints": prepass.hints(c["input"], now)})
for n in NOWS:
    now = dt.datetime.fromisoformat(n)
    for p in PHRASES:
        hint_rows.append({"input": p, "now": n, "hints": prepass.hints(p, now)})

# ---- rendered user turns
render_rows = [{"id": c["id"], "user": r.render_user(user_tpl, c)} for c in test + blind]

# ---- interpret: every recorded attempt, plus synthetic raws
SYN_CASE = "c01"  # Wed 2026-10-07 14:30, nine active tasks (ids 12..34)
A = '{"type":"create_task","title":"Call plumber","kind":"TASK","category":"OTHER","importance":2,"due":"2026-10-08","time":null,"recurrence":null,"leadDays":null,"notes":null}'
SYN = [
    A, "```json\n{\"actions\":[" + A + "]}\n```", "```\n[" + A + "]\n```", "Sure! Here you go: {\"actions\":[" + A + "]} hope that helps",
    "[" + A + "]", '{"type":"complete_task","taskId":"15"}', '{"type":"complete_task","taskId":15.0}',
    '{"actions":[{"type":"update_task","taskId":12,"changes":{"due":"2026-11-03","time":null,"notes":null}}]}',
    '{"actions":[{"type":"update_task","taskId":12,"changes":{"due":"2026-11-03"}}}',
    '{"actions":[{"type":"update_task","taskId":12,"changes":{"due":"2026-11-03"}}',
    '{"actions":[{"type":"update_task","taskId":12,"changes":{"time":null}}]}',
    '{"actions":[{"type":"update_task","taskId":12,"changes":{}}]}',
    '{"actions":[{"type":"create_task","title":"Gym","kind":"TASK","category":"HEALTH","importance":2,"due":null,"time":"18:00","recurrence":"WEEKLY:SAT,TUE","leadDays":null,"notes":null}]}',
    '{"actions":[{"type":"create_task","title":"Gym","kind":"TASK","category":"HEALTH","importance":2,"due":null,"time":"18:00","recurrence":" weekly:sat,tue , mon","leadDays":null,"notes":null}]}',
    '{"actions":[{"type":"create_task","title":"Gym","kind":"TASK","category":"HEALTH","importance":2,"due":null,"time":"18:00","recurrence":"WEEKLY: sat, Tue,SAT","leadDays":null,"notes":null}]}',
    '{"actions":[{"type":"create_task","title":"SIP","kind":"BILL","category":"OTHER","importance":2,"due":null,"time":null,"recurrence":"MONTHLY:05","leadDays":3,"notes":null}]}',
    '{"actions":[{"type":"create_task","title":"SIP","kind":"BILL","category":"BILLS","importance":2,"due":"2026-02-30","time":null,"recurrence":"YEARLY:02-30","leadDays":null,"notes":null}]}',
    '{"actions":[{"type":"create_task","title":"SIP","kind":"BILL","category":"BILLS","importance":2,"due":"2026-10-30","time":"24:00","recurrence":"MONTHLY:32","leadDays":61,"notes":null}]}',
    '{"actions":[{"type":"create_task","title":"","kind":"CHORE","category":"BILLS","importance":5,"due":"2026-10-30","time":null,"recurrence":null,"leadDays":-1,"notes":null,"extra":1}]}',
    '{"actions":[{"type":"create_task","title":"X","kind":"TASK"}]}',
    '{"actions":[{"type":"create_task","title":"X","kind":"TASK","category":"OTHER","importance":"2","due":"2026-10-08","time":"9:00","recurrence":null,"leadDays":"3","notes":5}]}',
    '{"actions":[{"type":"create_task","title":"' + "x" * 81 + '","kind":"TASK","category":"OTHER","importance":2,"due":"2026-10-08","time":null,"recurrence":null,"leadDays":null,"notes":null}]}',
    '{"actions":[{"type":"snooze_task","taskId":15,"until":"2026-10-09T09:00"}]}',
    '{"actions":[{"type":"snooze_task","taskId":15,"until":"2026-02-30T09:00"}]}',
    '{"actions":[{"type":"snooze_task","taskId":15,"until":"2026-10-01T09:00"}]}',
    '{"actions":[{"type":"snooze_task","taskId":15,"until":"2026-10-09 09:00"}]}',
    '{"actions":[{"type":"complete_task","taskId":99}]}',
    '{"actions":[{"type":"delete_task","taskId":12},{"type":"complete_task","taskId":15}]}',
    '{"actions":[{"type":"remind","taskId":12}]}', '{"actions":["hello", 5, null]}', '{"actions":[{"taskId":12}]}',
    '{"actions":[{"type":5}]}', '{"actions":[]}', '{"actions":[' + ",".join(['{"type":"query","filter":"all"}'] * 6) + ']}',
    '{"actions":[{"type":"query","filter":"due_today"}],"note":"x"}', '{"result":"none"}', '{"actions":{"type":"query","filter":"all"}}',
    '{"actions":[{"type":"query","filter":"tomorrow"}]}', '{"actions":[{"type":"clarify","question":""}]}',
    '{"actions":[{"type":"clarify","question":"Which one?"},{"type":"clarify","question":"Which two?"}]}',
    "I can't help with that.", "", "{", '{"actions":[{"type":"clarify","question":"say \\"hi\\" }"}]}',
    '{"actions":[{"type":"clarify" "question":"x"}]}', '{"actions":[{"type":"clarify","question":"x",}]}',
    '{"actions":[{"type":"clarify","question":"x"},]}', '{actions:[]}', '{"actions":[{"type":"query","filter":"all"}]} trailing {"x":1}',
    '[{"type":"query","filter":"all"}] and more', '{"actions":[{"type":"complete_task","taskId":12}]}]]',
    '{"actions":[{"type":"complete_task","taskId":012}]}', '{"actions":[{"type":"complete_task","taskId":1e1}]}',
    '{"actions":[{"type":"complete_task","taskId":true}]}', '{"actions":[{"type":"complete_task","taskId":NaN}]}',
    '{"actions":[{"type":"clarify","question":"tab\there"}]}', '{"actions":[{"type":"clarify","question":"\\u00e9\\n ok"}]}',
    '{"actions":[{"type":"clarify","question":"bad \\q escape"}]}',
    '{"actions":[{"type":"update_task","taskId":"12","changes":{"due":"2026-11-03","recurrence":"MONTHLY:03","priority":3}}]}',
    '{"actions":[{"type":"update_task","taskId":12,"changes":"due tomorrow"}]}',
    '{"actions":[{"type":"create_task","title":"Rent","kind":"BILL","category":"BILLS","importance":2,"due":"2026-10-05","time":null,"recurrence":null,"leadDays":null,"notes":null}]}',
    '{"actions":[{"type":"create_task","title":"X","kind":"TASK","category":"OTHER","importance":2,"due":"0000-01-01","time":null,"recurrence":null,"leadDays":null,"notes":null}]}',
    '  \n {"actions" : [ {"type" : "query" , "filter" : "overdue" } ] }  ',
    '{"actions":[{"type":"clarify","question":"x"}]}}',
]
# (case id, input override) pairs for guard behaviour on synthetic raws
SYN_GUARD = [
    ("c01", "bill paid", '{"actions":[{"type":"complete_task","taskId":15}]}'),
    ("c01", "light bill paid", '{"actions":[{"type":"complete_task","taskId":15}]}'),
    ("c01", "bijli ka bill bhar diya", '{"actions":[{"type":"complete_task","taskId":15}]}'),
    ("c01", "rnt paid", '{"actions":[{"type":"complete_task","taskId":12}]}'),
    ("c01", "dahi khatam", '{"actions":[{"type":"delete_task","taskId":21}]}'),
    ("c01", "paid the broadband bill", '{"actions":[{"type":"complete_task","taskId":34}]}'),
    ("c01", "pasport renewal done", '{"actions":[{"type":"complete_task","taskId":27}]}'),
    ("c01", "gym wala task hata do", '{"actions":[{"type":"delete_task","taskId":31},{"type":"delete_task","taskId":12}]}'),
    ("c01", "move rent to the 28th at 5 pm", '{"actions":[{"type":"update_task","taskId":12,"changes":{"due":"2026-10-27","time":"16:00"}}]}'),
    ("c01", "rent every month on the 5th", '{"actions":[{"type":"update_task","taskId":12,"changes":{"recurrence":"MONTHLY:6"}}]}'),
    ("c01", "remind me about rent on friday", '{"actions":[{"type":"snooze_task","taskId":12,"until":"2026-10-10T18:00"}]}'),
    ("c01", "remind me about rent on friday 6 pm", '{"actions":[{"type":"snooze_task","taskId":12,"until":"2026-10-10T09:00"}]}'),
    ("c01", "pay gas bill on 20th and remind 2 days before", '{"actions":[{"type":"create_task","title":"Gas bill","kind":"BILL","category":"OTHER","importance":2,"due":"2026-10-21","time":null,"recurrence":null,"leadDays":2,"notes":null}]}'),
    ("c01", "pay gas bill on 20th", '{"actions":[{"type":"create_task","title":"Gas bill","kind":"BILL","category":"BILLS","importance":2,"due":"2026-10-21","time":null,"recurrence":null,"leadDays":2,"notes":null}]}'),
    ("c01", "gym every tuesday and saturday at 6", '{"actions":[{"type":"create_task","title":"Gym","kind":"TASK","category":"HEALTH","importance":2,"due":null,"time":null,"recurrence":"WEEKLY:TUE","leadDays":null,"notes":null}]}'),
    ("c01", "yoga daily", '{"actions":[{"type":"create_task","title":"Yoga","kind":"TASK","category":"HEALTH","importance":2,"due":null,"time":null,"recurrence":"YEARLY:03-15","leadDays":null,"notes":null}]}'),
    ("c01", "water plants", '{"actions":[{"type":"create_task","title":"Water","kind":"TASK","category":"PERSONAL","importance":2,"due":null,"time":null,"recurrence":"MONTHLY:LAST","leadDays":null,"notes":null}]}'),
    ("c01", "milk tomorrow and bread on friday", '{"actions":[{"type":"create_task","title":"Milk","kind":"TASK","category":"GROCERY","importance":2,"due":"2026-10-07","time":null,"recurrence":null,"leadDays":null,"notes":null},{"type":"create_task","title":"Bread","kind":"TASK","category":"GROCERY","importance":2,"due":"2026-10-07","time":null,"recurrence":null,"leadDays":null,"notes":null}]}'),
    ("c01", "lic premium paid and add milk tomorrow", '{"actions":[{"type":"complete_task","taskId":18},{"type":"create_task","title":"Milk","kind":"TASK","category":"GROCERY","importance":2,"due":"2026-10-09","time":null,"recurrence":null,"leadDays":null,"notes":null}]}'),
    ("c01", "pay the bill", '{"actions":[{"type":"complete_task","taskId":15},{"type":"complete_task","taskId":34}]}'),
    ("c01", "electricity bill paid", '{"actions":[{"type":"complete_task","taskId":15}]}'),
    ("c01", "Electric bill recharge", '{"actions":[{"type":"complete_task","taskId":15},{"type":"complete_task","taskId":23}]}'),
]


def interpret(case, text, raw, timeout=False):
    obj, perr = r.normalize(raw)
    if timeout:
        obj, perr = None, "timeout"
    row = {"normalized": obj if perr is None else None, "normError": perr}
    if perr:
        row.update(errors=[perr], warnings=[], actions=None, notes=[])
        return row
    errs, warns = r.validate(obj, case, validator)
    row.update(errors=errs, warnings=warns)
    if errs:
        row.update(actions=None, notes=[])
        return row
    now = dt.datetime.fromisoformat(case["now"])
    acts, notes = prepass.guard(json.loads(json.dumps(obj["actions"])), text, case["activeTasks"], now, fill=True)
    row.update(actions=acts, notes=notes)
    return row


interp_rows = []
mismatch = []
results = {"final": load(AI / "results-20261008-004018-final-v2-code.jsonl"), "blind": load(blind_results)}
for set_name, rows in results.items():
    for res in rows:
        case = cases[res["id"]]
        for k, att in enumerate(res["attempts"]):
            row = {"set": set_name, "case": res["id"], "attempt": k, "input": case["input"], "raw": att["raw"],
                   "timeout": bool(att.get("timeout"))}
            row.update(interpret(case, case["input"], att["raw"], bool(att.get("timeout"))))
            interp_rows.append(row)
        # Does today's Python reproduce the recorded outcome? (rescore semantics: final = last attempt)
        last = res["attempts"][-1]
        x = interpret(case, case["input"], last["raw"], bool(last.get("timeout")))
        obj = {"actions": x["actions"]} if x["actions"] is not None else None
        sc = r.score(case, obj, x["errors"] if x["actions"] is None else [])
        if sc["outcome"] != res["outcome"]:
            mismatch.append((set_name, res["id"], res["outcome"], sc["outcome"]))
for raw in SYN:
    case = cases[SYN_CASE]
    row = {"set": "syn", "case": SYN_CASE, "attempt": 0, "input": case["input"], "raw": raw, "timeout": False}
    try:
        row.update(interpret(case, case["input"], raw))
    except Exception as e:  # the Python crashes on some inputs; recorded so Kotlin can document the deviation
        row.update(crash=f"{type(e).__name__}: {e}")
    interp_rows.append(row)
for cid, text, raw in SYN_GUARD:
    case = cases[cid]
    row = {"set": "guard", "case": cid, "attempt": 0, "input": text, "raw": raw, "timeout": False}
    row.update(interpret(case, text, raw))
    interp_rows.append(row)

OUT.mkdir(parents=True, exist_ok=True)


def dump(name, rows):
    with (OUT / name).open("w", encoding="utf-8", newline="\n") as f:
        for x in rows:
            f.write(json.dumps(x, ensure_ascii=False) + "\n")


dump("golden-hints.jsonl", hint_rows)
dump("golden-render.jsonl", render_rows)
dump("golden-interpret.jsonl", interp_rows)
print("hints", len(hint_rows), "render", len(render_rows), "interpret", len(interp_rows))
print("crashes", [x["raw"][:60] for x in interp_rows if "crash" in x])
print("recorded-outcome mismatches with today's Python:", mismatch)
