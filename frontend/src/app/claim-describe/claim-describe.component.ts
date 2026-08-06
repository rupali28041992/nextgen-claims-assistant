import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ClaimService } from '../services/claim.service';

@Component({
  selector: 'app-claim-describe',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './claim-describe.component.html'
})
export class ClaimDescribeComponent {
  @Input({ required: true }) claimId!: string;
  @Output() confirmed = new EventEmitter<string>();

  description = '';
  suggestedClaimType: string | null = null;
  confidence = 0;
  selectedClaimType = '';

  readonly claimTypes = ['Auto Accident', 'Property Damage', 'Theft', 'Medical', 'Travel Delay'];

  constructor(private claimService: ClaimService) {}

  submitDescription(): void {
    this.claimService.describe(this.claimId, this.description).subscribe(response => {
      this.suggestedClaimType = response.suggestedClaimType;
      this.confidence = response.confidence;
      this.selectedClaimType = response.suggestedClaimType ?? '';
    });
  }

  confirm(): void {
    if (!this.selectedClaimType) {
      return;
    }
    this.claimService.confirmType(this.claimId, this.selectedClaimType).subscribe(() => {
      this.confirmed.emit(this.selectedClaimType);
    });
  }
}
