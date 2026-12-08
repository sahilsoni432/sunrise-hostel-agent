const test = require('node:test');
const assert = require('node:assert/strict');
const { redactText, redactIncident } = require('./redact.js');

test('redacts email addresses', () => {
  assert.equal(redactText('Contact jane.doe+ops@example.com'), 'Contact [REDACTED_EMAIL]');
});

test('redacts card-like numbers before phone numbers', () => {
  assert.equal(redactText('Card 4111 1111 1111 1111'), 'Card [REDACTED_NUMBER]');
  assert.equal(redactText('Card 3782-822463-10005'), 'Card [REDACTED_NUMBER]');
});

test('redacts phone numbers', () => {
  assert.equal(redactText('Call +1 (212) 555-0198'), 'Call [REDACTED_PHONE]');
});

test('redacts remaining long digit runs', () => {
  assert.equal(redactText('Reference 123456789'), 'Reference [REDACTED_NUMBER]');
});

test('redacts qualified token-like strings and preserves error codes', () => {
  const prefixedTokens = ['sk_', 'pk_', 'rk_', 'gsk_', 'ghp_', 'gho_', 'github_pat_', 'xoxb-', 'xoxp-', 'AIza', 'AKIA', 'ASIA']
    .map((prefix) => `${prefix}${'1'.repeat(14)}`);
  const redacted = redactText([
    ...prefixedTokens,
    'sk_live_51HxAbCdEf123456789',
    'AKIAIOSFODNN7EXAMPLE',
    '3f2a9c1e-7b4d-4e8a-9f10-2c3d4e5f6a7b',
    `${'a'.repeat(39)}1`,
  ].join(' | '));
  assert.equal(redacted, Array(prefixedTokens.length + 4).fill('[REDACTED_TOKEN]').join(' | '));
  for (const errorCode of ['ERR_PAYMENT_DECLINED_402', 'PAYMENT_GATEWAY_TIMEOUT_504', 'ORD20241208XYZ99']) {
    assert.equal(redactText(errorCode), errorCode);
  }
});

test('keeps dates and clock times intact', () => {
  for (const value of ['2026-12-08', '2026-12-08 10:30', '10:30']) {
    assert.equal(redactText(value), value);
  }
});

test('keeps short codes and small numbers unchanged', () => {
  const examples = ['HTTP 503', 'error E1042', 'ORD-2024-1234', 'around 200 customers', '45'];
  for (const example of examples) {
    assert.equal(redactText(example), example);
  }
});

test('redactIncident redacts all fields and reports unique types and counts', () => {
  const email = 'jane@example.com';
  const phone = '212-555-0198';
  const card = '4111111111111111';
  const token = 'sk_live_51HxABCDEF123456';
  const result = redactIncident({
    error_summary: `Contact ${email} or ${phone}`,
    specific_error: `Card ${card}; token ${token}`,
    users_affected: '200',
    minutes_since_start: '45',
  });
  const serialized = JSON.stringify(result);
  for (const original of [email, phone, card, token]) {
    assert.equal(serialized.includes(original), false);
  }
  assert.equal(result.redaction_count, 4);
  assert.deepEqual(result.redacted_types, ['email', 'number', 'phone', 'token']);
  assert.equal(result.error_summary, 'Contact [REDACTED_EMAIL] or [REDACTED_PHONE]');
});
