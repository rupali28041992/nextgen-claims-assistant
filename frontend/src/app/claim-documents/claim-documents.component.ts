import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, OnInit, Output } from '@angular/core';
import { ClaimDocumentResult } from '../models/claim-session.model';
import { ClaimService } from '../services/claim.service';

@Component({
  selector: 'app-claim-documents',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './claim-documents.component.html'
})
export class ClaimDocumentsComponent implements OnInit {
  @Input({ required: true }) claimId!: string;
  @Output() done = new EventEmitter<void>();

  requiredDocuments: string[] = [];
  results: Record<string, ClaimDocumentResult> = {};

  constructor(private claimService: ClaimService) {}

  ngOnInit(): void {
    this.claimService.getRequiredDocuments(this.claimId).subscribe(docs => {
      this.requiredDocuments = docs;
    });
  }

  onFileSelected(docType: string, event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    if (!file) {
      return;
    }
    this.claimService.uploadDocument(this.claimId, docType, file).subscribe(result => {
      this.results[docType] = result;
    });
  }

  allUploaded(): boolean {
    return this.requiredDocuments.length > 0
      && this.requiredDocuments.every(doc => this.results[doc]?.status === 'valid');
  }

  continue(): void {
    this.done.emit();
  }
}
