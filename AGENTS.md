# Notes for coding agents

This file is the same in SpacePixels, JTransient and JPlateSolve, and on every machine.

When changing this file, update all three sibling copies together and verify that their contents are identical. Keep machine-specific details in the ignored local-environment files.

<!-- root-toc:start -->
## Contents

- [Repository instructions](#repository-instructions)
- [Working habits](#working-habits)
- [Code Review Rules](#code-review-rules)
<!-- root-toc:end -->

## Repository instructions

1. **Read the [Working rules](DEVELOPER.md#working-rules) first.** Before changing code, read the [Principles](DEVELOPER.md#principles) and the sections that cover the affected code. Follow the build, test and real-data instructions that apply to the task.
2. **Read `LOCAL-ENVIRONMENT.txt`** in the repository root, if it exists. It holds this machine's paths: tools, test datasets, scratch folders and memory limits. Keep it limited to machine configuration and resource locations; task summaries, experiment results and recovery instructions belong in the task's scratch folder. It is git-ignored and differs per machine. Never commit it, and never copy its paths into tracked files, commit messages or published reports. If it is missing and you need a path, ask the maintainer.
3. **Pending work** is in `DESIGN-IMPROVEMENTS.md` (design and refactoring) and `FEATURE-REQUESTS.md` (functionality). An item there is a proposal, not an instruction to implement it; discuss before changing code, unless the maintainer has decided it.
4. **The three repositories are developed together.** SpacePixels is the application; JTransient (detection engine) and JPlateSolve (plate solving) are its libraries, usually checked out side by side. A library change updates its SpacePixels callers in the same piece of work.
5. **Branch policy.** For work assigned to an individual agent, work directly on the current branch (normally `master` or `main`); do not create or switch to a separate task or feature branch. Create a new branch only when the maintainer explicitly starts an agent collaboration. The collaborating agents use that shared branch.

## Working habits

- Give a brief progress update at least every minute during ongoing work, and sooner when there is a meaningful finding, problem or change of direction.
- Keep diagnostic programs, test outputs and harnesses in a scratch folder outside the repositories.
- Stage only your own changes; leave unrelated working-tree edits alone.
- Always commit and push your own completed, verified changes following the commit rules in [DEVELOPER.md](DEVELOPER.md), unless waiting on a required pre-commit check (such as reporting real-data regression differences) or told otherwise.
- When you are unsure whether something is wanted, ask rather than guess.

## Code Review Rules

Report evidence-backed, actionable findings. For each finding, cite the affected code and explain the practical consequence. If you find none, say “No actionable findings” and mention any material limits on what you verified. Apply fixes only when the maintainer asks.
