#!/usr/bin/env python3
"""The var slim: local declarations whose written type costs more than one token become `var`.

    python3 scripts/slim_var.py measure   # tokens a pass would take back now (nothing is changed)
    python3 scripts/slim_var.py apply     # rewrite, then prove it; lines that fail the proof go back

Why it is safe to run blind. `List<Mob> mobs = lmobs;` and `var mobs = lmobs;` compile to the same
bytecode whenever the initialiser already has the written type, and the Plugin Hub's size bot counts
the second as fewer tokens. `apply` does not trust that: it rewrites line for line (so line numbers
hold), then puts back
  1. every line javac rejects (a field, a lambda that slipped through, an ambiguous inference), and
  2. every line inside a method whose bytecode no longer matches the dump taken before the rewrite
     (`javap -p -c -l`, constant-pool indices masked). A declaration whose initialiser is a narrower
     type than the one written turns an interface call into a class call: that is a difference, so
     it goes back.
What was put back is remembered in scripts/slim_var_refused.txt (file, then the line as written),
so the next `measure` reports only tokens that are really there. Edit a refused line and it is a
candidate again.

Never a candidate: a field, a diamond `new X<>(`, `List.of` / `Map.of` / `Set.of`, an empty-collection
factory, null, a lambda, a method reference, or a type that already costs one token (int, String).

First used for slim 23 (2026-12-09): 574 lines, about 1,000 of the bot's tokens, all 258 classes
bytecode-identical. JAVA_HOME must point at the JDK the build uses.
"""
import glob
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "src", "main", "java")
REFUSED = os.path.join(ROOT, "scripts", "slim_var_refused.txt")
BOT_OVER_LEXED = 1.105  # as check_tokens.py

TYPE = r"(?:[A-Z]\w*(?:\.[A-Z]\w*)*(?:<[^=;()]*>)?(?:\[\])*|(?:int|long|double|boolean|char|byte|float)(?:\[\])+)"
DECL = re.compile(r"^(\s*)(" + TYPE + r")\s+(\w+)\s*=\s*(.+);\s*$")
CONT = re.compile(r"^(\s*)(" + TYPE + r")\s+(\w+)\s*=\s*([^;]*[^;{\s])\s*$")
FOR = re.compile(r"(for \()(" + TYPE + r")(\s+\w+\s*:\s)")
TRY = re.compile(r"^(\s*try \()(" + TYPE + r")(\s+\w+\s*=)")
BAD = re.compile(r"^(null\b|\{|new \w[\w.]*<>\s*\(|.*->|.*::)")
NEVER = ("List.of(", "Map.of(", "Set.of(", "emptyList", "emptyMap", "emptySet", " ? null", ": null")
STRINGS = re.compile(r'"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'')

_count = None


def tokens(text):
    global _count
    if _count is None:
        import tiktoken
        enc = tiktoken.get_encoding("o200k_base")
        _count = lambda s: len(enc.encode(s, disallowed_special=()))
    return _count(text)


def files():
    return sorted(glob.glob(os.path.join(SRC, "**", "*.java"), recursive=True))


def read(path):
    return open(path, encoding="utf-8", newline="").read().split("\n")


def write(path, lines):
    open(path, "w", encoding="utf-8", newline="").write("\n".join(lines))


def refused():
    """{file name: {line as written}} - what an earlier proof put back."""
    out = {}
    if os.path.exists(REFUSED):
        for row in open(REFUSED, encoding="utf-8").read().split("\n"):
            if "\t" in row and not row.startswith("#"):
                name, line = row.split("\t", 1)
                out.setdefault(name, set()).add(line)
    return out


def rewrite(lines, skip):
    """(new lines, lexed tokens saved, 1-based numbers of the lines changed)."""
    out, saved, changed, depth = [], 0, [], 0
    for number, line in enumerate(lines, 1):
        code = STRINGS.sub('""', line).split("//")[0]
        new = line
        # Depth 2 and deeper is inside a method (or a nested type, where javac refuses a var field).
        if depth >= 2 and line.strip() not in skip:
            gain = 0
            m = DECL.match(line) or CONT.match(line)
            t = TRY.match(line)
            if m and tokens(m.group(2)) > 1 and not BAD.match(m.group(4).strip()) \
                    and not any(word in m.group(4) for word in NEVER):
                new = m.group(1) + "var " + m.group(3) + " = " + m.group(4) + (";" if DECL.match(line) else "")
                gain = tokens(m.group(2)) - 1
            elif t and tokens(t.group(2)) > 1:
                new = t.group(1) + "var" + t.group(3) + line[t.end():]
                gain = tokens(t.group(2)) - 1
            else:
                def loop_variable(found):
                    nonlocal gain
                    if tokens(found.group(2)) > 1:
                        gain += tokens(found.group(2)) - 1
                        return found.group(1) + "var" + found.group(3)
                    return found.group(0)
                new = FOR.sub(loop_variable, line)
            if new != line:
                saved += gain
                changed.append(number)
        depth += code.count("{") - code.count("}")
        out.append(new)
    return out, saved, changed


def available():
    """The bot's tokens a pass would take back now; what check_tokens.py prints."""
    skip = refused()
    lexed = 0
    for path in files():
        lexed += rewrite(read(path), skip.get(os.path.basename(path), ()))[1]
    return round(lexed * BOT_OVER_LEXED)


def gradle(*tasks):
    script = os.path.join(ROOT, "build", "tmp", "slim_var_maxerrs.gradle")
    os.makedirs(os.path.dirname(script), exist_ok=True)
    open(script, "w").write("allprojects { tasks.withType(JavaCompile).configureEach {\n"
                            "    options.compilerArgs += ['-Xmaxerrs', '20000', '-Xmaxwarns', '0'] } }\n")
    wrapper = os.path.join(ROOT, "gradlew.bat" if os.name == "nt" else "gradlew")
    run = subprocess.run([wrapper, *tasks, "-q", "--init-script", script], cwd=ROOT,
                         capture_output=True, text=True, errors="replace")
    return run.returncode, run.stdout + run.stderr


def dump():
    home = os.environ.get("JAVA_HOME")
    javap = os.path.join(home, "bin", "javap") if home else "javap"
    classes = sorted(glob.glob(os.path.join(ROOT, "build", "classes", "java", "main", "**", "*.class"), recursive=True))
    out = []
    for i in range(0, len(classes), 50):
        out.append(subprocess.run([javap, "-p", "-c", "-l", *classes[i:i + 50]],
                                  capture_output=True, text=True, errors="replace").stdout)
    return "".join(out)


def methods(text):
    """{(source file, class header, member header): (code lines, source line numbers)}."""
    out = {}
    source = cls = member = None
    code, lines, table = [], set(), False

    def flush():
        if cls and member:
            out[(source, cls, member)] = (code[:], set(lines))

    for raw in text.split("\n"):
        line = raw.rstrip()
        if line.startswith("Compiled from"):
            flush()
            source = re.search(r'"(.*)"', line).group(1)
            cls = member = None
            code, lines, table = [], set(), False
            continue
        if cls is None:
            if re.search(r"\b(class|interface|enum)\b", line):
                cls = line
            continue
        if re.match(r"^  \S.*[;{]$", line):
            flush()
            member = line
            code, lines, table = [], set(), False
            continue
        s = line.strip()
        if s == "LineNumberTable:":
            table = True
            continue
        if table:
            m = re.match(r"line (\d+): \d+", s)
            if m:
                lines.add(int(m.group(1)))
                continue
            table = False
        if s and s != "Code:":
            code.append(re.sub(r"#\d+(, +\d+)?", "#", s))
    flush()
    return out


def apply():
    code, log = gradle("compileJava")
    if code:
        print(log[-3000:])
        return 1
    before = methods(dump())
    skip = refused()
    paths = {os.path.basename(p): p for p in files()}
    original, candidates = {}, {}
    estimate = 0
    for name, path in paths.items():
        lines = read(path)
        new, saved, changed = rewrite(lines, skip.get(name, ()))
        if changed:
            original[name] = lines
            candidates[name] = set(changed)
            write(path, new)
            estimate += saved
    total = sum(len(v) for v in candidates.values())
    print(f"candidates: {total} lines in {len(candidates)} files, about {round(estimate * BOT_OVER_LEXED):,} tokens")
    if not total:
        print("nothing to do")
        return 0
    back = []

    def put_back(name, numbers):
        lines = read(paths[name])
        done = 0
        for number in numbers:
            if number in candidates.get(name, ()):
                lines[number - 1] = original[name][number - 1]
                candidates[name].discard(number)
                back.append((name, original[name][number - 1].strip()))
                done += 1
        write(paths[name], lines)
        return done

    def restore_all():
        for name in original:
            write(paths[name], original[name])

    for attempt in range(1, 60):
        code, log = gradle("compileJava", "compileTestJava")
        if not code:
            break
        errors = set(re.findall(r"([A-Za-z0-9_]+\.java):(\d+): error", log))
        done = 0
        for name, number in errors:
            number = int(number)
            if name not in candidates:
                continue
            # The error is on the declaration, or on a later use of it: the nearest candidates above.
            done += put_back(name, [number] if number in candidates[name]
                             else sorted((c for c in candidates[name] if c < number), reverse=True)[:4])
        print(f"compile {attempt}: {len(errors)} errors, {done} lines put back")
        if not done:
            restore_all()
            print(log[-3000:])
            print("x a compile error no candidate explains; every file is back as it was")
            return 1
    for attempt in range(1, 20):
        after = methods(dump())
        differ = [k for k in before if k not in after or before[k][0] != after[k][0]]
        added = [k for k in after if k not in before]
        print(f"bytecode {attempt}: {len(differ)} methods differ, {len(added)} new")
        if not differ and not added:
            break
        done = 0
        for source, cls, member in differ:
            numbers = before[(source, cls, member)][1]
            if numbers and source in candidates:
                done += put_back(source, [c for c in sorted(candidates[source]) if min(numbers) - 1 <= c <= max(numbers) + 1])
        if not done:
            restore_all()
            print("x a bytecode difference no candidate explains; every file is back as it was")
            return 1
        code, log = gradle("compileJava", "compileTestJava")
        if code:
            restore_all()
            print(log[-3000:])
            return 1
    else:
        restore_all()
        print("x the bytecode never settled; every file is back as it was")
        return 1
    kept = sum(len(v) for v in candidates.values())
    if back:
        known = refused()
        fresh = sorted({row for row in back if row[1] not in known.get(row[0], ())})
        head = "" if os.path.exists(REFUSED) else \
            "# Lines scripts/slim_var.py tried as `var` and put back: file, tab, the line as written.\n"
        with open(REFUSED, "a", encoding="utf-8", newline="\n") as f:
            f.write(head + "".join(name + "\t" + line + "\n" for name, line in fresh))
    print(f"kept {kept} lines, put back {len(back)}; every method's bytecode is as before")
    return 0


if __name__ == "__main__":
    mode = sys.argv[1] if len(sys.argv) > 1 else "measure"
    if mode == "apply":
        sys.exit(apply())
    print(f"var slim available: about {available():,} tokens (python3 scripts/slim_var.py apply)")
