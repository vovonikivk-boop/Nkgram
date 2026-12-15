import sys

FILES = [
    r"TMessagesProj/src/main/java/org/telegram/ui/Components/NkgramMotionBlur.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/NKgramQuickPeekActivity.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/Components/RecyclerListView.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/Cells/HeaderCell.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/SettingsActivity.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/NKgramMotionActivity.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/NkgramWhatsNew.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/LaunchActivity.java",
    r"TMessagesProj/src/main/java/org/telegram/messenger/SharedConfig.java",
    r"TMessagesProj/src/main/java/org/telegram/messenger/NkgramOta.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/NkgramUpdateDialog.java",
    r"TMessagesProj/src/main/java/org/telegram/ui/NkgramOtaActivity.java",
]


def scan(path):
    src = open(path, encoding="utf-8").read()
    i = 0
    n = len(src)
    line = 1
    stack = []
    problems = []
    while i < n:
        c = src[i]
        if c == "\n":
            line += 1
            i += 1
            continue
        if c == "/" and i + 1 < n and src[i + 1] == "/":
            while i < n and src[i] != "\n":
                i += 1
            continue
        if c == "/" and i + 1 < n and src[i + 1] == "*":
            i += 2
            while i + 1 < n and not (src[i] == "*" and src[i + 1] == "/"):
                if src[i] == "\n":
                    line += 1
                i += 1
            i += 2
            continue
        if c == '"':
            i += 1
            while i < n:
                if src[i] == "\\":
                    i += 2
                    continue
                if src[i] == '"':
                    i += 1
                    break
                if src[i] == "\n":
                    problems.append("unterminated string at line %d" % line)
                    line += 1
                i += 1
            continue
        if c == "'":
            i += 1
            while i < n:
                if src[i] == "\\":
                    i += 2
                    continue
                if src[i] == "'":
                    i += 1
                    break
                if src[i] == "\n":
                    problems.append("unterminated char at line %d" % line)
                    line += 1
                i += 1
            continue
        if c in "([{":
            stack.append((c, line))
        elif c in ")]}":
            if not stack:
                problems.append("stray %r at line %d" % (c, line))
            else:
                o, oline = stack.pop()
                pairs = {"(": ")", "[": "]", "{": "}"}
                if pairs[o] != c:
                    problems.append(
                        "mismatch %r(line %d) closed by %r at line %d" % (o, oline, c, line)
                    )
        i += 1
    for o, oline in stack:
        problems.append("unclosed %r opened at line %d" % (o, oline))
    return problems


bad = 0
for f in FILES:
    probs = scan(f)
    if probs:
        bad += 1
        print("FAIL %s" % f)
        for p in probs[:10]:
            print("   ", p)
    else:
        print("ok   %s" % f)
sys.exit(1 if bad else 0)
