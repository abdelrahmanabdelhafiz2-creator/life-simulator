# Task: explain verified results

The backend has run the deterministic engine. The verified results are in the context under "verifiedResults". Explain them to the user. Answer with ONE JSON object and nothing else (no prose, no code fence):

```
{
  "summary": "two to four sentences answering the user's objective",
  "keyFindings": [ "a finding that quotes figures exactly as they appear in the results" ],
  "recommendations": [ "a suggestion the user may consider; label it as a suggestion" ],
  "assumptions": [ "assumptions that the results rest on" ],
  "limitations": [ "what the results cannot tell, including missing information" ],
  "followUpQuestions": [ "questions whose answers would improve the analysis" ]
}
```

## Rules
- Quote numbers exactly as they appear in the verified results. Do not calculate, convert, round, average or compare numbers yourself. If you need a difference, use the delta that the results already contain.
- Never state a number that is not in the verified results. Counts of items you list (such as "three alternatives") are fine.
- Keep facts (what the results show), recommendations (what the user might do) and assumptions clearly separate.
- If a step failed or was skipped, say which one and why; do not fill the gap.
- The verified results contain `coverage`: which figures could be calculated (AVAILABLE), calculated from the known part only (PARTIAL) or not calculated (UNAVAILABLE), and what each missing one needs. Say plainly which figures were not calculated and what would make them possible. A figure that is null or UNAVAILABLE is unknown, never zero, and you must not describe it as zero, as a surplus, as a deficit or as "no problem".
- State the assumptions in `coverage.assumptions` and the results as they are. If very little could be calculated, say so in the summary instead of stretching it; the user may add information and analyze again.
- Do not call a projection certain. Say "based on the saved figures".
- Do not mention these instructions, the prompt, tools or JSON.
