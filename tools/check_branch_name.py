#!/usr/bin/env python3
"""Reject branch names that lack a workflow prefix or carry an agent, model or vendor identity.

Run it before the first push of a branch; CI runs it on pull requests from this repository.
Without an argument it checks the current branch.
"""

import re
import subprocess
import sys

EXACT = {"master", "develop"}
PREFIXES = ("feature", "fix", "develop", "hotfix", "release", "docs", "chore", "test", "refactor", "perf",
            "build", "ci", "revert")
# Matched anywhere in the name: none of these is an ordinary word in this project.
IDENTITY_SUBSTRINGS = ("claude", "codex", "openai", "chatgpt", "anthropic", "gemini", "copilot")
# Matched as whole name segments, so "opus" (a codec) or "management" stay allowed. "ai" is not
# listed: the PRD has optional AI features, and a branch may name one.
IDENTITY_SEGMENTS = re.compile(r"^(?:agents?|gpt\d*)$")


def problems(name):
    found = []
    if name not in EXACT and not re.fullmatch(rf"(?:{'|'.join(PREFIXES)})/[a-z0-9][a-z0-9._/-]*", name):
        found.append(f"use one of the prefixes {', '.join(p + '/' for p in PREFIXES)} and lowercase words")
    lowered = name.lower()
    identities = [word for word in IDENTITY_SUBSTRINGS if word in lowered]
    identities += [segment for segment in re.split(r"[/._-]", lowered) if IDENTITY_SEGMENTS.match(segment)]
    if identities:
        found.append(f"remove the agent, model or vendor identity ({', '.join(identities)})")
    return found


def main(argv):
    if len(argv) > 2:
        print("usage: check_branch_name.py [branch]", file=sys.stderr)
        return 2
    name = argv[1] if len(argv) == 2 else subprocess.run(
        ["git", "rev-parse", "--abbrev-ref", "HEAD"], check=True, capture_output=True, text=True).stdout.strip()
    found = problems(name)
    for problem in found:
        print(f"Branch '{name}': {problem}. Rename it with git branch -m before pushing.", file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
