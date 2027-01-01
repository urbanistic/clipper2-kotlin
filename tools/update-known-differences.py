"""Writes the differences found by the last `./gradlew jvmTest` to known-differences.txt. Review the diff afterwards:
a case may only be added with a reason."""
import html
import re
from pathlib import Path

root = Path(__file__).parent.parent
report = html.unescape((root / "build/test-results/jvmTest/TEST-clipper2.ReferenceTest.xml").read_text("utf-8"))
file = root / "src/commonTest/resources/reference/known-differences.txt"
header, *lines = file.read_text("utf-8").splitlines()
known = dict(line.split(" ", 1) for line in lines)
for key, cases in re.findall(r"for this state:\n(\S+) ?([\d ]*)", report):
    if cases:
        known[key] = cases
    else:
        known.pop(key, None)
file.write_text("\n".join([header] + [f"{key} {known[key]}" for key in sorted(known)]) + "\n", "utf-8", newline="\n")
