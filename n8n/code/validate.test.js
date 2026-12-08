const test = require('node:test');
const assert = require('node:assert/strict');
const { validateDecision, normalizeTeamName, findTeam } = require('./validate.js');

const teams = [
  {
    team: 'Payments backend',
    owns: 'payment processing',
    typical_symptoms_reported: 'checkout errors',
    on_call_contact: 'payments-oncall@shopnow.example',
    escalation_channel: '#payments-oncall',
  },
  {
    team: 'Accounts and login',
    owns: 'account access',
    typical_symptoms_reported: 'login failures',
    on_call_contact: 'accounts-oncall@shopnow.example',
    escalation_channel: '#accounts-login',
  },
];

function incident(overrides = {}) {
  return {
    error_summary: 'Checkout errors',
    specific_error: '',
    users_affected: '200 customers',
    minutes_since_start: '40',
    users_affected_estimate: 200,
    severity_hint: 'medium',
    severity_reason: '~200 users -> medium',
    urgency: 'ongoing',
    urgency_reason: 'started 40 minutes ago -> ongoing',
    redaction_count: 0,
    redacted_types: [],
    ...overrides,
  };
}

function decision(overrides = {}) {
  return {
    severity: 'medium',
    team: 'Payments backend',
    on_call_contact: 'payments-oncall@shopnow.example',
    escalation_channel: '#payments-oncall',
    additional_team: 'none',
    additional_team_contact: 'none',
    additional_team_channel: 'none',
    why_this_team: 'This team owns payment processing.',
    first_action: 'Post the incident in #payments-oncall.',
    customer_message: 'We will share an update soon.',
    ...overrides,
  };
}

function check(result, name) {
  return result.checks.find((entry) => entry.name === name);
}

test('all seven checks pass and team matching trims case-insensitively', () => {
  assert.equal(normalizeTeamName('  PAYMENTS Backend '), 'payments backend');
  assert.equal(findTeam(teams, ' payments BACKEND '), teams[0]);
  const result = validateDecision({
    decision: decision({ team: '  PAYMENTS BACKEND ' }),
    incident: incident(),
    teams,
  });
  assert.equal(result.validation_status, 'passed');
  assert.equal(result.checks.length, 7);
  assert.ok(result.checks.every((entry) => entry.passed));
  assert.deepEqual(Object.keys(result.incident), [
    'error_summary',
    'specific_error',
    'users_affected',
    'minutes_since_start',
    'users_affected_estimate',
    'severity_hint',
    'severity_reason',
    'urgency',
    'urgency_reason',
    'redaction_count',
    'redacted_types',
  ]);
});

test('silently normalizes matched primary and additional team names', () => {
  const result = validateDecision({
    decision: decision({
      team: '  PAYMENTS BACKEND ',
      additional_team: ' accounts AND LOGIN ',
      additional_team_contact: 'accounts-oncall@shopnow.example',
      additional_team_channel: '#accounts-login',
    }),
    incident: incident(),
    teams,
  });
  assert.equal(result.decision.team, 'Payments backend');
  assert.equal(result.decision.additional_team, 'Accounts and login');
  assert.deepEqual(result.corrections, []);
  assert.equal(result.validation_status, 'passed');
});

test('normalizes look-alike dashes and narrow spaces without corrections', () => {
  const result = validateDecision({
    decision: decision({
      severity: 'high',
      first_action: 'Contact payments\u2011oncall@shopnow.example now and post the incident in #payments\u2011oncall.',
      why_this_team: '  Payments\u202Fprocessing  ',
    }),
    incident: incident({ severity_hint: 'high' }),
    teams,
  });
  assert.equal(result.decision.first_action, 'Contact payments-oncall@shopnow.example now and post the incident in #payments-oncall.');
  assert.equal(result.decision.why_this_team, 'Payments processing');
  assert.equal(check(result, 'first_action_fits_severity').passed, true);
  assert.deepEqual(result.corrections, []);
  assert.equal(result.validation_status, 'passed');
});

test('fills empty additional contact fields with none silently', () => {
  const result = validateDecision({
    decision: decision({
      additional_team: ' NONE ',
      additional_team_contact: '',
      additional_team_channel: '',
    }),
    incident: incident(),
    teams,
  });
  assert.equal(result.decision.additional_team_contact, 'none');
  assert.equal(result.decision.additional_team_channel, 'none');
  assert.deepEqual(result.corrections, []);
  assert.equal(result.validation_status, 'passed');
});

test('rejects vague on-call and escalation-channel wording', () => {
  const result = validateDecision({
    decision: decision({
      severity: 'high',
      first_action: 'Contact the on\u2011call now and post in the escalation channel.',
    }),
    incident: incident({ severity_hint: 'high' }),
    teams,
  });
  assert.equal(check(result, 'first_action_fits_severity').passed, false);
  assert.equal(result.decision.first_action, 'Contact payments-oncall@shopnow.example now and post the incident in #payments-oncall.');
});

test('unknown primary team is not guessed and needs human review', () => {
  const result = validateDecision({
    decision: decision({ team: 'Payments operations' }),
    incident: incident(),
    teams,
  });
  assert.equal(result.validation_status, 'needs_review');
  assert.equal(check(result, 'team_in_directory').passed, false);
  assert.equal(check(result, 'contact_from_sheet').passed, false);
  assert.equal(result.decision.team, 'Payments operations');
  assert.equal(result.corrections.length, 0);
});

test('corrects primary contact and escalation channel from the sheet', () => {
  const result = validateDecision({
    decision: decision({ on_call_contact: 'old@example.com', escalation_channel: '#old-channel' }),
    incident: incident(),
    teams,
  });
  assert.equal(result.validation_status, 'corrected');
  assert.equal(result.decision.on_call_contact, teams[0].on_call_contact);
  assert.equal(result.decision.escalation_channel, teams[0].escalation_channel);
  assert.equal(check(result, 'contact_from_sheet').passed, false);
  assert.deepEqual(result.corrections.slice(0, 2), [
    'on_call_contact changed from "old@example.com" to "payments-oncall@shopnow.example" (taken from the Team Directory)',
    'escalation_channel changed from "#old-channel" to "#payments-oncall" (taken from the Team Directory)',
  ]);
});

test('accepts no additional team and fixes a valid additional team contact', () => {
  const noAdditionalTeam = validateDecision({
    decision: decision({ additional_team: ' NONE ' }),
    incident: incident(),
    teams,
  });
  assert.equal(check(noAdditionalTeam, 'additional_team_valid').passed, true);

  const additionalTeam = validateDecision({
    decision: decision({
      additional_team: ' accounts AND LOGIN ',
      additional_team_contact: 'wrong@example.com',
      additional_team_channel: '#wrong',
    }),
    incident: incident(),
    teams,
  });
  assert.equal(additionalTeam.validation_status, 'corrected');
  assert.equal(additionalTeam.decision.additional_team_contact, teams[1].on_call_contact);
  assert.equal(additionalTeam.decision.additional_team_channel, teams[1].escalation_channel);
  assert.equal(check(additionalTeam, 'additional_team_valid').passed, false);
  assert.equal(additionalTeam.corrections.length, 2);
});

test('sets an unknown additional team and its contact fields to none', () => {
  const result = validateDecision({
    decision: decision({
      additional_team: 'Unknown team',
      additional_team_contact: 'old@example.com',
      additional_team_channel: '#old',
    }),
    incident: incident(),
    teams,
  });
  assert.equal(result.validation_status, 'corrected');
  assert.equal(result.decision.additional_team, 'none');
  assert.equal(result.decision.additional_team_contact, 'none');
  assert.equal(result.decision.additional_team_channel, 'none');
  assert.equal(check(result, 'additional_team_valid').passed, false);
  assert.equal(result.corrections.length, 1);
});

test('warns on a valid severity mismatch without changing it', () => {
  const result = validateDecision({
    decision: decision({
      severity: 'high',
      first_action: 'Contact payments-oncall@shopnow.example immediately and post in #payments-oncall.',
    }),
    incident: incident({ severity_hint: 'medium' }),
    teams,
  });
  assert.equal(result.validation_status, 'passed_with_warning');
  assert.equal(result.decision.severity, 'high');
  assert.deepEqual(result.corrections, []);
  assert.deepEqual(check(result, 'severity_consistent'), {
    name: 'severity_consistent',
    passed: false,
    detail: 'agent changed severity from medium to high',
  });
});

test('corrects an invalid severity to the incident hint', () => {
  const result = validateDecision({
    decision: decision({ severity: 'critical' }),
    incident: incident({ severity_hint: 'medium' }),
    teams,
  });
  assert.equal(result.validation_status, 'corrected');
  assert.equal(result.decision.severity, 'medium');
  assert.equal(check(result, 'severity_consistent').passed, false);
  assert.match(result.corrections[0], /severity changed from "critical" to "medium"/);
});

test('replaces first actions with the template for each severity', () => {
  const expected = {
    high: 'Contact payments-oncall@shopnow.example now and post the incident in #payments-oncall.',
    medium: 'Post the incident in #payments-oncall and contact payments-oncall@shopnow.example if no one acknowledges it within 15 minutes.',
    low: 'Log a ticket for the Payments backend team and post a short note in #payments-oncall.',
  };
  for (const [severity, template] of Object.entries(expected)) {
    const result = validateDecision({
      decision: decision({ severity, first_action: 'Review the incident.' }),
      incident: incident({ severity_hint: severity }),
      teams,
    });
    assert.equal(result.decision.first_action, template);
    assert.equal(check(result, 'first_action_fits_severity').passed, false);
    assert.ok(result.corrections.includes(`first_action changed to the ${severity}-severity template`));
  }
});

test('replaces customer messages with the template for each urgency', () => {
  const templates = {
    new: 'We are aware of the issue and our team is looking into it now. We will share an update soon.',
    ongoing: 'Our team is working on the issue right now. We will share the next update within 30 minutes.',
    prolonged: 'We are sorry this is taking longer than expected. Our team is still working on it and we will share the next update within 30 minutes.',
  };
  for (const [urgency, template] of Object.entries(templates)) {
    const result = validateDecision({
      decision: decision({ customer_message: 'We are investigating.' }),
      incident: incident({ urgency }),
      teams,
    });
    assert.equal(result.decision.customer_message, template);
    assert.equal(check(result, 'tone_matches_urgency').passed, false);
  }
});

test('replaces redacted text in action and customer message', () => {
  const result = validateDecision({
    decision: decision({
      first_action: 'Post the incident in #payments-oncall [REDACTED_EMAIL].',
      customer_message: 'We will share an update [REDACTED_NUMBER].',
    }),
    incident: incident(),
    teams,
  });
  assert.equal(check(result, 'no_redacted_text').passed, false);
  assert.equal(result.decision.first_action, 'Post the incident in #payments-oncall and contact payments-oncall@shopnow.example if no one acknowledges it within 15 minutes.');
  assert.equal(result.decision.customer_message, 'Our team is working on the issue right now. We will share the next update within 30 minutes.');
  assert.equal(result.corrections.length, 2);
});
