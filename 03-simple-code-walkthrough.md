# NextGen Claims Assistant — Simple Explanation (Read This First)

The other docs (`01-high-level-design.md`, `02-technical-design.md`) are
detailed reference material. This one is just: **what is each piece, in
plain words, and how do they actually talk to each other.**

## 1. What each piece is, in one line

| Piece | What it actually is | Think of it like |
|---|---|---|
| **Angular** | The webpage the customer sees and clicks buttons on | The storefront |
| **Spring Boot** | Your Java backend program — the ONE thing you run with `mvn spring-boot:run` | The shop's back office |
| **Temporal** | A separate program that remembers "where each claim is up to" so nothing gets lost | A very reliable notebook that never forgets, even if the office burns down and gets rebuilt |
| **GoRules** | A separate program where you build "if this, then that" rule tables using a visual editor (no coding) | An Excel-like rulebook the business team can edit themselves |
| **MongoDB** | A database — just stores a copy of each claim's info for reports | A filing cabinet |

**Key idea:** Temporal, GoRules, and MongoDB are three separate programs running on their own, listening on their own network ports. Spring Boot is the only one that talks to all three. Angular only ever talks to Spring Boot — it doesn't know the other three exist.

```
Angular  ──talks to──▶  Spring Boot  ──talks to──▶  Temporal
                              │
                              ├──talks to──▶  GoRules
                              │
                              └──talks to──▶  MongoDB
```

## 2. Why do we even need Temporal and GoRules? (the "why bother" question)

Without them, you'd write something like:

```java
if (description.contains("car")) {
    claimType = "Auto Accident";
}
// ...and keep this claim's progress in a variable that disappears
// the moment the server restarts.
```

That's simple but fragile in two specific ways:
- **If the Java backend restarts** (crash, redeploy, server reboot) while a customer is halfway through a claim, all progress is lost — unless you build your own "save everything to the database after every single step" logic. **Temporal does this automatically.** It's a separate program that remembers exactly which step every claim is on, so if Spring Boot restarts, the claim just picks up where it left off.
- **If the business team wants to change a rule** ("actually, Theft claims should also ask for a receipt"), someone has to edit Java code and redeploy. **GoRules lets the rules live in a visual table**, editable by a non-programmer, with no redeploy.

Neither is required to make the app "work" — they solve specific real problems. If you just want the simplest possible version running, you could skip both and hardcode rules in Java (that was Phase 1, described in the docs) — but the code you have now uses Temporal + GoRules, so this doc explains that version.

## 3. The one confusing part: Spring Boot runs as TWO things at once

This is usually the part that trips people up. When you run:

```
cd backend
mvn spring-boot:run
```

**One Java program starts, but it does two unrelated jobs inside itself:**

```
┌───────────────────────────────────────────────┐
│         Spring Boot process (one program)        │
│                                                    │
│   JOB 1: Web server                                │
│   - listens on port 8081                            │
│   - handles requests like POST /api/claims/describe │
│   - this is ClaimController.java                     │
│                                                        │
│   JOB 2: Temporal Worker                               │
│   - runs quietly in the background                      │
│   - constantly asks Temporal Server "any work for me?"  │
│   - when yes, it runs your workflow/agent code            │
│   - this is set up in TemporalConfig.java                  │
└───────────────────────────────────────────────┘
```

These two jobs don't call each other directly in Java code. **Job 1 talks to Job 2 through Temporal Server** — like sending a letter through the post office instead of shouting across the room, even though the sender and receiver are in the same building.

## 4. One click, traced all the way through — in plain steps

Scenario: customer types "My car got hit while parked" and clicks a button.

```
STEP 1   Browser sends the text to Spring Boot
         Angular → POST /api/claims/{id}/describe → ClaimController.describe()

STEP 2   Spring Boot asks Temporal to run the "describe" step
         ClaimController doesn't do any thinking itself. It just says to
         Temporal: "for claim {id}, run the describe step with this text."
         (In code: workflowStub(id).describe(text) )

STEP 3   Temporal hands that work to the Worker (Job 2, same program)
         Temporal Server receives the request and gives it to whichever
         Worker is listening — which happens to be the SAME Spring Boot
         process, just its background half.

STEP 4   The workflow code runs — this is where the "6 agents" live
         ClaimSubmissionWorkflowImpl.describe() runs and calls two agents:
           - runIntentAgent(text)
           - runClassificationAgent(text)

STEP 5   Each agent asks GoRules for the actual decision
         "Agent" doesn't mean AI/LLM here — it just means "a Java method
         that packages up the input as JSON, sends it to GoRules over a
         normal HTTP call, and gets a JSON answer back."
         Example: sends {"description": "my car got hit..."}
                  gets back {"claimType": "Auto Accident", "confidence": 0.8}

STEP 6   The result is saved to MongoDB (just for record-keeping)
         and also handed back up the chain: GoRules → Agent → Workflow
         → Temporal → Spring Boot → Angular

STEP 7   Angular shows the answer
         "We think this is an Auto Accident claim — confirm?"
```

Every other button click (confirm type, submit answers, upload a document,
view readiness score, submit) follows this exact same 7-step shape — only
the specific agent and GoRules rule table change.

## 5. Where is the "AI" in all this?

Nowhere is there an LLM (no ChatGPT-style model). What's happening instead:

- **GoRules tables** = simple decision logic ("if description contains these words, it's probably this claim type") — built visually, not with code, and editable by a business person.
- Calling this "AI agents" (as in the original business overview) is a labeling choice — each of the 6 steps is a self-contained decision unit with a fixed input/output, which is the same shape an "agent" has, just powered by rule tables instead of a language model.

## 6. What you need running, and in what order, to test this yourself

```
1. Start MongoDB          (just needs to be running, nothing to configure first)
2. Start Temporal Server   (gives you a Web UI too — you can literally watch
                             claims move through their steps)
3. Start GoRules server    (open its editor, build the 6 rule tables —
                             see gorules-decision-specs.md for exactly what
                             to put in each one)
4. mvn spring-boot:run      (this is Job 1 + Job 2 from section 3, together)
5. npm start (Angular)      (only talks to step 4, nothing else)
```

If step 4 won't start, it's almost always because step 1, 2, or 3 wasn't
running yet, or the address/port in `application.yml` doesn't match where
that service is actually listening — check those two things first before
anything else.

## 7. Quick glossary — the words that keep coming up

| Term | Plain meaning |
|---|---|
| Workflow | "The recipe for one claim" — the sequence of steps a claim goes through |
| Activity | "One step in the recipe" — e.g. "check the claim type," "check a document" |
| Update | "Ask the recipe a question and wait for the answer" — how Spring Boot talks to a running workflow |
| Decision (GoRules) | "One rule table" — e.g. the table that decides claim type from keywords |
| Read-model | "A copy for reports" — MongoDB's copy of the claim, not the real/live version (Temporal holds the live version) |
