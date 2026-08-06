import { CommonModule } from '@angular/common';
import { Component, Input, OnInit } from '@angular/core';
import { ReadinessResponse } from '../models/claim-session.model';
import { ClaimService } from '../services/claim.service';

@Component({
  selector: 'app-claim-review',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './claim-review.component.html'
})
export class ClaimReviewComponent implements OnInit {
  @Input({ required: true }) claimId!: string;

  readiness: ReadinessResponse | null = null;
  submitted = false;

  readonly submitThreshold = 0.7;

  constructor(private claimService: ClaimService) {}

  ngOnInit(): void {
    this.claimService.getReadiness(this.claimId).subscribe(result => {
      this.readiness = result;
    });
  }

  canSubmit(): boolean {
    return (this.readiness?.readinessScore ?? 0) >= this.submitThreshold;
  }

  submit(): void {
    this.claimService.submitClaim(this.claimId).subscribe(() => {
      this.submitted = true;
    });
  }
}
