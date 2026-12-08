const test = require('node:test');
const assert = require('node:assert/strict');
const { formatAnswer } = require('./format.js');

function validated(overrides = {}) {
  return {
    incident: {
      urgency: 'ongoing',
      urgency_reason: 'started 40 minutes ago -> ongoing',
    },
    decision: {
      severity: 'high',
      team: 'Payments backend',
      on_call_contact: 'payments-oncall@shopnow.example',
      escalation_channel: '#payments-oncall',
      additional_team: 'none',
      additional_team_contact: 'none',
      additional_team_channel: 'none',
      why_this_team: 'This team owns payment processing.',
      first_action: 'Contact payments-oncall now and post in #payments-oncall.',
      customer_message: 'We will share an update soon.',
    },
    checks: Array.from({ length: 7 }, (_, index) => ({
      name: `check_${index + 1}`,
      passed: true,
      detail: 'passed',
    })),
    corrections: [],
    validation_status: 'passed',
    ...overrides,
  };
}

test('formats passed recommendation as plain text with started minutes', () => {
  const result = formatAnswer(validated());
  assert.equal(result.final_answer, [
    'INCIDENT ROUTING RECOMMENDATION',
    'Severity: HIGH | Urgency: ONGOING (started 40 minutes ago)',
    'Team to contact: Payments backend',
    '  On-call contact: payments-oncall@shopnow.example',
    '  Escalation channel: #payments-oncall',
    'Also involve: none',
    'Why this team: This team owns payment processing.',
    'Do this first: Contact payments-oncall now and post in #payments-oncall.',
    'Tell customers: "We will share an update soon."',
    'Checks: 7 of 7 passed',
  ].join('\n'));
  assert.equal(result.validation_status, 'passed');
});

test('formats additional team and correction summary', () => {
  const result = formatAnswer(validated({
    decision: {
      ...validated().decision,
      additional_team: 'Accounts and login',
      additional_team_contact: 'accounts-oncall@shopnow.example',
      additional_team_channel: '#accounts-login',
    },
    checks: Array.from({ length: 7 }, (_, index) => ({
      name: `check_${index + 1}`,
      passed: index !== 1,
      detail: index === 1 ? 'contact changed' : 'passed',
    })),
    corrections: ['on_call_contact changed from "old" to "current" (taken from the Team Directory)'],
    validation_status: 'corrected',
  }));
  assert.match(result.final_answer, /Also involve: Accounts and login \(accounts-oncall@shopnow\.example, #accounts-login\)/);
  assert.match(result.final_answer, /Checks: 6 of 7 passed; 1 correction made: on_call_contact changed from "old" to "current" \(taken from the Team Directory\)/);
});

test('formats warning and needs-review statuses', () => {
  const warning = formatAnswer(validated({
    checks: Array.from({ length: 7 }, (_, index) => ({
      name: `check_${index + 1}`,
      passed: index !== 3,
      detail: index === 3 ? 'agent changed severity from medium to high' : 'passed',
    })),
    validation_status: 'passed_with_warning',
  }));
  assert.match(warning.final_answer, /Checks: 6 of 7 passed; warning: agent changed severity from medium to high/);

  const review = formatAnswer(validated({
    checks: Array.from({ length: 7 }, (_, index) => ({
      name: `check_${index + 1}`,
      passed: index !== 0,
      detail: index === 0 ? 'team "Unknown" is not in the Team Directory' : 'passed',
    })),
    validation_status: 'needs_review',
  }));
  assert.ok(review.final_answer.startsWith('NEEDS HUMAN REVIEW: the suggested team is not in the Team Directory.\n'));
  assert.match(review.final_answer, /Checks: 6 of 7 passed$/);
});
