from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import check_branch_name as branches


class BranchNameTests(unittest.TestCase):
    def test_accepts_workflow_prefixes_and_the_long_lived_branches(self):
        for name in ("master", "develop", "fix/device-report-track-not-strict", "feature/m7-usb", "release/1.x",
                     "chore/release-guards-for-2-0", "perf/library-fling", "fix/opus-decoding",
                     "feature/ai-tagging", "fix/usage-management", "fix/user-agent-header",
                     "revert-452-chore/move-repo-rules-into-checks"):
            self.assertEqual([], branches.problems(name), name)

    def test_rejects_names_without_a_workflow_prefix(self):
        for name in ("audit-agent-text", "patch-1", "Fix/Upper", "wip/thing", "fix/", "451-issue-branch", "revert-x"):
            self.assertTrue(branches.problems(name), name)

    def test_rejects_agent_model_and_vendor_identities_even_with_a_prefix(self):
        for name in ("claude/audit-agent-text-pruning-5cec2b", "codex/implement-ui-shell", "fix/claude-review",
                     "feature/gpt5-notes", "fix/gpt-5-review", "feature/gpt4o-notes", "fix/gpts",
                     "chore/agent-cleanup", "chore/agent-instructions-audit", "docs/openai-notes", "feature/chatgpt",
                     "fix/gemini", "fix/sonnet-review", "fix/haiku", "fix/fable-review", "feature/deepseek",
                     "fix/user-agent-from-codex"):
            self.assertTrue(any("identity" in p for p in branches.problems(name)), name)

    def test_cli_reports_the_problem_and_fails(self):
        self.assertEqual(1, branches.main(["check_branch_name.py", "codex/implement-ui-shell"]))
        self.assertEqual(0, branches.main(["check_branch_name.py", "fix/device-report-track-not-strict"]))


if __name__ == "__main__":
    unittest.main()
