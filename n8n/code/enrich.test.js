const test = require('node:test');
const assert = require('node:assert/strict');
const { estimateUsers, parseMinutes, severityHint, urgency, enrichIncident } = require('./enrich.js');

test('estimates users from numbers and magnitude words', () => {
  assert.equal(estimateUsers('about 1,200'), 1200);
  assert.equal(estimateUsers('2k affected'), 2000);
  assert.equal(estimateUsers('1.5k affected'), 1500);
  assert.equal(estimateUsers('a few hundred customers'), 300);
  assert.equal(estimateUsers('several hundred customers'), 300);
  assert.equal(estimateUsers('a few thousand customers'), 3000);
  assert.equal(estimateUsers('a customer'), 1);
  assert.equal(estimateUsers('a few customers'), 5);
  assert.equal(estimateUsers('several customers'), 30);
  assert.equal(estimateUsers('hundreds of customers'), 200);
  assert.equal(estimateUsers('everyone'), 1000);
  assert.equal(estimateUsers('not specified'), null);
});

test('parses hours and plain minute values', () => {
  assert.equal(parseMinutes('2 hours'), 120);
  assert.equal(parseMinutes('1.5h'), 90);
  assert.equal(parseMinutes('1h30'), 90);
  assert.equal(parseMinutes('1h 30m'), 90);
  assert.equal(parseMinutes('1 hour 30 minutes'), 90);
  assert.equal(parseMinutes('half an hour'), 30);
  assert.equal(parseMinutes('an hour'), 60);
  assert.equal(parseMinutes('90 min'), 90);
  assert.equal(parseMinutes('since 10:30'), null);
  assert.equal(parseMinutes('10:30'), null);
  assert.equal(parseMinutes('40'), 40);
  assert.equal(parseMinutes('45'), 45);
  assert.equal(parseMinutes('unknown'), null);
});

test('assigns every base severity band and handles unknown impact', () => {
  assert.equal(severityHint({ users_affected: '20' }).level, 'low');
  assert.equal(severityHint({ users_affected: '50' }).level, 'medium');
  assert.equal(severityHint({ users_affected: '499' }).level, 'medium');
  assert.equal(severityHint({ users_affected: '500' }).level, 'high');
  assert.equal(severityHint({ users_affected: 'unknown' }).level, 'medium');
  assert.equal(severityHint({ users_affected: 'unknown' }).reason, 'user impact unknown -> medium');
});

test('raises severity for critical keywords and caps it at high', () => {
  const lowRaise = severityHint({ users_affected: '20', specific_error: 'Refund error' });
  assert.equal(lowRaise.level, 'medium');
  assert.match(lowRaise.reason, /mentions refund -> raised to medium/i);
  const raised = severityHint({ users_affected: 'about 200', error_summary: 'Payment checkout failing' });
  assert.equal(raised.level, 'high');
  assert.match(raised.reason, /~200 users \(from "about 200"\) -> medium; mentions payment -> raised to high/i);
  const capped = severityHint({ users_affected: '900', specific_error: 'Site down' });
  assert.equal(capped.level, 'high');
  assert.match(capped.reason, /remains high \(maximum\)/);
});

test('recognizes HTTP-style server error signals, not bare status numbers', () => {
  const positiveSignals = [
    'HTTP 500', 'HTTP 503', 'error 500', 'error 503', '500 error', '503 error',
    'status 500', 'status 503', 'service unavailable', 'internal server error',
  ];
  for (const error_summary of positiveSignals) {
    assert.equal(severityHint({ users_affected: '20', error_summary }).level, 'medium', error_summary);
  }
  assert.equal(severityHint({
    users_affected: '20',
    error_summary: '500 customers cannot search',
  }).level, 'low');
});

test('assigns every urgency band and handles unknown start time', () => {
  assert.equal(urgency({ minutes_since_start: '14' }).level, 'new');
  assert.equal(urgency({ minutes_since_start: '15' }).level, 'ongoing');
  assert.equal(urgency({ minutes_since_start: '59' }).level, 'ongoing');
  assert.equal(urgency({ minutes_since_start: '60' }).level, 'prolonged');
  assert.equal(urgency({ minutes_since_start: 'unknown' }).level, 'ongoing');
});

test('enriches input fields with derived values and reasons', () => {
  const input = {
    error_summary: 'Checkout outage',
    specific_error: '',
    users_affected: 'about 200 customers',
    minutes_since_start: '2 hours',
  };
  const result = enrichIncident(input);
  assert.deepEqual(result, {
    ...input,
    users_affected_estimate: 200,
    minutes_since_start_number: 120,
    severity_hint: 'high',
    severity_reason: '~200 users (from "about 200 customers") -> medium; mentions checkout -> raised to high',
    urgency: 'prolonged',
    urgency_reason: 'started 120 minutes ago -> prolonged',
  });
});
