import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, OnInit, Output } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { QuestionField } from '../models/claim-session.model';
import { ClaimService } from '../services/claim.service';

@Component({
  selector: 'app-claim-questions',
  standalone: true,
  imports: [CommonModule, ReactiveFormsModule],
  templateUrl: './claim-questions.component.html'
})
export class ClaimQuestionsComponent implements OnInit {
  @Input({ required: true }) claimId!: string;
  @Output() answered = new EventEmitter<void>();

  fields: QuestionField[] = [];
  form = new FormGroup({});

  constructor(private claimService: ClaimService) {}

  ngOnInit(): void {
    this.claimService.getQuestions(this.claimId).subscribe(fields => {
      this.fields = fields;
      const group: Record<string, FormControl> = {};
      fields.forEach(field => {
        group[field.name] = new FormControl('', field.required ? Validators.required : []);
      });
      this.form = new FormGroup(group);
    });
  }

  submit(): void {
    if (this.form.invalid) {
      return;
    }
    this.claimService.submitAnswers(this.claimId, this.form.value).subscribe(() => {
      this.answered.emit();
    });
  }
}
