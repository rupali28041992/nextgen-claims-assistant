import { CommonModule } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { ClaimDescribeComponent } from './claim-describe/claim-describe.component';
import { ClaimDocumentsComponent } from './claim-documents/claim-documents.component';
import { ClaimQuestionsComponent } from './claim-questions/claim-questions.component';
import { ClaimReviewComponent } from './claim-review/claim-review.component';
import { ClaimService } from './services/claim.service';

type Step = 'describe' | 'questions' | 'documents' | 'review';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, ClaimDescribeComponent, ClaimQuestionsComponent, ClaimDocumentsComponent, ClaimReviewComponent],
  templateUrl: './app.component.html'
})
export class AppComponent implements OnInit {
  claimId: string | null = null;
  step: Step = 'describe';

  constructor(private claimService: ClaimService) {}

  ngOnInit(): void {
    this.claimService.createClaim().subscribe(({ claimId }) => {
      this.claimId = claimId;
    });
  }

  onTypeConfirmed(): void {
    this.step = 'questions';
  }

  onAnswered(): void {
    this.step = 'documents';
  }

  onDocumentsDone(): void {
    this.step = 'review';
  }
}
