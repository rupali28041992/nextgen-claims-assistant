export interface DescribeResponse {
  intentSummary: string;
  urgency: 'normal' | 'high';
  suggestedClaimType: string | null;
  claimReason: string | null;
  confidence: number;
}

export interface QuestionField {
  name: string;
  label: string;
  type: 'text' | 'date' | 'boolean' | 'number';
  required: boolean;
}

export interface ClaimDocumentResult {
  docType: string;
  fileRef: string;
  status: 'pending' | 'valid' | 'unreadable' | 'wrong-type';
  issues: string[];
}

export interface ReadinessResponse {
  readinessScore: number;
  missingItems: string[];
  suggestions: string[];
}
