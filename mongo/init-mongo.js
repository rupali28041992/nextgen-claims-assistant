// Run with: mongosh mongodb://localhost:27017 init-mongo.js
//
// Phase 2/3 note: claimTypeRules, questionTemplates, documentRequirements,
// and validationRules (Phase 1 lookup collections) have moved to GoRules
// decision models — see ../mongo/gorules-decision-specs.md. This script now
// only creates the `claims` collection, which is the MongoDB READ-MODEL
// projection the Temporal workflow writes to after each step. Temporal
// itself is the source of truth for in-flight claim state; MongoDB is for
// reporting/support tooling.

db = db.getSiblingDB("nextgen_claims");

db.createCollection("claims", {
  validator: {
    $jsonSchema: {
      bsonType: "object",
      required: ["status", "createdAt"],
      properties: {
        description: { bsonType: "string" },
        intentSummary: { bsonType: "string" },
        urgency: { enum: ["normal", "high"] },
        claimType: { bsonType: ["string", "null"] },
        claimReason: { bsonType: ["string", "null"] },
        classificationConfidence: { bsonType: "double" },
        answers: { bsonType: "object" },
        documents: {
          bsonType: "array",
          items: {
            bsonType: "object",
            properties: {
              docType: { bsonType: "string" },
              fileRef: { bsonType: "string" },
              status: { enum: ["pending", "valid", "unreadable", "wrong-type"] },
              issues: { bsonType: "array" }
            }
          }
        },
        readinessScore: { bsonType: "double" },
        missingItems: { bsonType: "array" },
        suggestions: { bsonType: "array" },
        status: { enum: ["DRAFT", "IN_PROGRESS", "READY", "SUBMITTED"] },
        createdAt: { bsonType: "date" },
        updatedAt: { bsonType: "date" }
      }
    }
  }
});

db.claims.createIndex({ status: 1 });

// Note: _id is a String here (the claim/workflow ID assigned by
// ClaimController.createClaim(), a UUID), not the default MongoDB
// ObjectId — this is set explicitly by ClaimAgentActivitiesImpl when it
// first writes the read-model for a given claimId.

print("nextgen_claims database initialized: " + db.getCollectionNames());
print("Rule/reference collections (claimTypeRules, questionTemplates, documentRequirements,");
print("validationRules) are now GoRules decision models — see gorules-decision-specs.md");
