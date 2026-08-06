import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import {
  ClaimDocumentResult,
  DescribeResponse,
  QuestionField,
  ReadinessResponse
} from '../models/claim-session.model';

@Injectable({ providedIn: 'root' })
export class ClaimService {
  private readonly baseUrl = 'http://localhost:8081/api/claims';

  constructor(private http: HttpClient) {}

  createClaim(): Observable<{ claimId: string }> {
    return this.http.post<{ claimId: string }>(this.baseUrl, {});
  }

  describe(claimId: string, text: string): Observable<DescribeResponse> {
    return this.http.post<DescribeResponse>(`${this.baseUrl}/${claimId}/describe`, { text });
  }

  confirmType(claimId: string, claimType: string): Observable<{ ack: boolean }> {
    return this.http.post<{ ack: boolean }>(`${this.baseUrl}/${claimId}/confirm-type`, { claimType });
  }

  getQuestions(claimId: string): Observable<QuestionField[]> {
    return this.http.get<QuestionField[]>(`${this.baseUrl}/${claimId}/questions`);
  }

  submitAnswers(claimId: string, answers: Record<string, unknown>): Observable<{ ack: boolean }> {
    return this.http.put<{ ack: boolean }>(`${this.baseUrl}/${claimId}/answers`, { answers });
  }

  getRequiredDocuments(claimId: string): Observable<string[]> {
    return this.http.get<string[]>(`${this.baseUrl}/${claimId}/required-documents`);
  }

  uploadDocument(claimId: string, docType: string, file: File): Observable<ClaimDocumentResult> {
    const formData = new FormData();
    formData.append('docType', docType);
    formData.append('file', file);
    return this.http.post<ClaimDocumentResult>(`${this.baseUrl}/${claimId}/documents`, formData);
  }

  getReadiness(claimId: string): Observable<ReadinessResponse> {
    return this.http.get<ReadinessResponse>(`${this.baseUrl}/${claimId}/readiness`);
  }

  submitClaim(claimId: string): Observable<{ status: string }> {
    return this.http.post<{ status: string }>(`${this.baseUrl}/${claimId}/submit`, {});
  }
}
