# How Kiro was used (evidence log)

This file feeds the required "Kiro usage report" of the submission. Fill it in as the work happens, with real dates, commits and screenshots (`docs/img/kiro/`). Answer each official question honestly, including what did not help.

## Timeline of Kiro-driven work

| Date | Feature | What it did | Evidence |
|---|---|---|---|
| 2026-11-23 | Steering | Seven steering files (always / fileMatch) | `.kiro/steering/` |
| 2026-11-23 | Specs | Draft requirements in EARS for four specs | `.kiro/specs/*/requirements.md` |
| 2026-11-23 | Hooks | Three command hooks | `.kiro/hooks/` |
| 2026-11-23 | Custom agent | Read-only `safety-reviewer` | `.kiro/agents/safety-reviewer.md` |
| | Analyze Requirements | | |
| | Design / tasks generated in the IDE | | |
| | Property-based tests | | |
| | Bugfix spec | | |
| | Plan mode | | |
| | Pencil MCP | | |
| | Kiro CLI trial | | |
| | Custom power | | |

## Answers to the official report questions

### 1. IDE, CLI, Web or Crew: how did they differ?
_Which surfaces were tried, for what task, and what changed._

### 2. Custom agents
_What `safety-reviewer` found, in which surface it was tested, how it changed the build._

### 3. Agent hooks
_Which workflows were automated. One concrete case where a hook caught a problem (file, commit)._

### 4. Spec-driven development vs vibe coding
_How specs were structured. Experiment result: same small component built both ways. Compare defects found, time spent, tests written._

| | Vibe coding | Spec-driven |
|---|---|---|
| Component | | |
| Time | | |
| Defects found later | | |
| Tests produced | | |

### 5. Steering
_Which file made the biggest difference, with an example of an answer it corrected._

### 6. MCP
_What Pencil and codegraph made possible or easier._

### 7. Property-based testing
_Which requirements became properties. Any counterexample found that unit tests would have missed._

### 8. Powers
_What was built or evaluated, and the decision._

## Experiments
Record anything tried and discarded (for example: two transport approaches compared using Fork conversation).

## Honest notes
What did not work or was not used, and why.
