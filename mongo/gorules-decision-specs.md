# GoRules Decision Model Specs (Phase 2)

GoRules decision graphs (`.jdm` files) are normally authored visually in the
GoRules editor and exported/versioned from there — hand-writing the JSON
graph format is not something that can be reliably verified without the
actual editor/engine available. This file specifies, per agent, exactly
what to build in the GoRules editor on the target machine: the input
schema, output schema, and the decision table rows. Recreate each as a
**Decision Table** node in a GoRules graph named per the `gorules.decisions.*`
keys in `application.yml`.

Every decision is called by `GoRulesClient.evaluate(decisionKey, input)` —
see `backend/src/main/java/com/nextgen/claims/gorules/GoRulesClient.java`.
**Verify the actual GoRules server REST evaluation path/contract** once
installed on the target machine; `gorules.evaluate-path-template` in
`application.yml` is a placeholder assumption, not a confirmed API.

---

## 1. `intent-decision`

**Input:** `{ description: string }`
**Output:** `{ intentSummary: string, urgency: "normal" | "high" }`

| Condition (description contains any of) | urgency |
|---|---|
| injured, injury, fire, flood, hospital, emergency, life-threatening | high |
| (none matched) | normal |

`intentSummary`: first sentence of `description`, truncated to 120 chars (can be a GoRules expression node, or left as a passthrough field — simplest to compute in the expression column: `substring(description, 0, 120)`).

---

## 2. `classification-decision`

**Input:** `{ description: string }`
**Output:** `{ claimType: string | null, claimReason: string | null, confidence: number }`

| Condition (description contains any of) | claimType | claimReason | confidence |
|---|---|---|---|
| car, collision, hit, vehicle, drove, crash | Auto Accident | "Matched Auto Accident keywords" | 0.8 |
| house, roof, fence, storm, flood, leak | Property Damage | "Matched Property Damage keywords" | 0.75 |
| stolen, theft, robbed, break-in, missing | Theft | "Matched Theft keywords" | 0.8 |
| injury, hospital, doctor, treatment, surgery | Medical | "Matched Medical keywords" | 0.75 |
| flight, delay, airline, cancelled, airport | Travel Delay | "Matched Travel Delay keywords" | 0.8 |
| (no rule matched) | null | null | 0.0 |

**Business rule enforced in the Java caller, not GoRules:** if `confidence < 0.6`, the portal falls back to manual claim-type selection (see `ClaimAgentActivitiesImpl.runClassificationAgent`, and `ClaimDescribeComponent` on the Angular side). Keep this threshold logic out of the decision table — it's a UI/business policy, not a classification rule.

---

## 3. `question-decision`

**Input:** `{ claimType: string }`
**Output:** `{ fields: [{ name, label, type, required }] }`

| claimType | fields |
|---|---|
| Auto Accident | dateOfIncident (date, required), location (text, required), otherPartyInvolved (boolean, required), policeReportFiled (boolean, required), vehiclePlateNumber (text, required) |
| Property Damage | dateOfIncident (date, required), propertyType (text, required), causeOfDamage (text, required) |
| Theft | dateOfIncident (date, required), policeReportFiled (boolean, required), itemsStolen (text, required) |
| Medical | dateOfTreatment (date, required), hospitalName (text, required), diagnosis (text, optional) |
| Travel Delay | flightNumber (text, required), delayDuration (number, required), airline (text, required) |

This is a pure lookup table (one row per claim type) — GoRules is used here mainly so claims-ops can edit/extend the question set per claim type without a deployment, matching the same table structure previously seeded into MongoDB's `questionTemplates` collection in Phase 1 (`mongo/init-mongo.js`).

---

## 4. `document-decision`

**Input:** `{ claimType: string, answers: object }`
**Output:** `{ requiredDocuments: string[] }`

| claimType | base required documents | conditional rule |
|---|---|---|
| Auto Accident | Driver's License, Vehicle Registration, Photos of Damage | if `answers.policeReportFiled == true`, add "Police Report" |
| Property Damage | Photos of Damage, Proof of Ownership | — |
| Theft | Photos/Proof of Ownership | if `answers.policeReportFiled == true`, add "Police Report" |
| Medical | Medical Bill, Discharge Summary | — |
| Travel Delay | Boarding Pass, Airline Delay Confirmation | — |

Model this as a decision table with a base-list column plus a second rule row (same `claimType`, condition on `answers.policeReportFiled`) whose output is unioned with the base row's output — or as two chained decision table nodes in the GoRules graph (base lookup → conditional-addition table), whichever the GoRules editor makes more natural.

---

## 5. `validation-decision`

**Input:** `{ docType: string, fileExtension: string, fileSizeBytes: number, extractedText: string }`
**Output:** `{ status: "valid" | "unreadable" | "wrong-type", issues: string[] }`

| docType | allowedTypes | maxSizeMb | requiredTextPatterns (any match) |
|---|---|---|---|
| Driver's License | jpg, png, pdf | 5 | license |
| Vehicle Registration | jpg, png, pdf | 5 | registration |
| Photos of Damage | jpg, png | 10 | (none) |
| Police Report | pdf | 10 | report, incident |
| Proof of Ownership | pdf, jpg, png | 5 | (none) |
| Photos/Proof of Ownership | jpg, png, pdf | 10 | (none) |
| Medical Bill | pdf | 5 | bill, invoice |
| Discharge Summary | pdf | 5 | discharge |
| Boarding Pass | pdf, jpg, png | 5 | (none) |
| Airline Delay Confirmation | pdf | 5 | delay |

**Rule logic:**
- `fileExtension` not in `allowedTypes` → add issue "File type not allowed", status = `wrong-type`.
- `fileSizeBytes / (1024*1024) > maxSizeMb` → add issue "File exceeds size limit".
- If `requiredTextPatterns` is non-empty and none found in `extractedText` (case-insensitive substring) → add issue "Content did not match expected patterns".
- `status = "valid"` only if no issues; otherwise `"unreadable"` (or `"wrong-type"` specifically for the file-type failure).

Note: `extractedText` is empty until an OCR step (Tesseract) is added upstream — see Phase 4 in the technical design roadmap. Until then, content-pattern rules will always fail to confirm a match; either leave `requiredTextPatterns` checks non-blocking (warning only) until OCR lands, or accept that those specific document types can't reach `valid` status yet. Decide this explicitly in the decision table rather than leaving it as an accidental gap.

---

## 6. `recommendation-decision`

**Input:** `{ claimType: string, answers: object, documents: [{ docType, status }] }`
**Output:** `{ readinessScore: number, missingItems: string[], suggestions: string[] }`

**Weighting (business rule, same as Phase 1):**
- 40% — required questions answered (needs the question set for `claimType`, i.e. this decision may need to call/reference `question-decision`'s output, or duplicate the required-field list — decide based on what's easiest to maintain in the GoRules editor; duplicating a short list per claim type in a second table is often simpler than cross-decision calls).
- 40% — proportion of `documents` with `status == "valid"`.
- 20% — 1.0 if no document has a non-empty `issues` list, else 0.0.

`readinessScore = 0.4 * questionScore + 0.4 * documentScore + 0.2 * issueScore`

`missingItems`: one entry per unanswered required question ("Answer for: <label>"), one entry per non-valid document ("Fix or replace document: <docType>").

`suggestions`: "Review document issues listed below and re-upload if needed." when any issues exist; "Claim looks complete. Ready to submit." when `missingItems` is empty and no issues.

This decision is the most complex of the six — if GoRules' decision-table format struggles to express the scoring arithmetic cleanly, keep the arithmetic in a GoRules **expression/function node** feeding from two simpler lookup tables (required-question-count-by-claimType, and the document/issue tallies), rather than forcing it into a single table.
