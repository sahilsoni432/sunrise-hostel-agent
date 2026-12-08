const TOKEN_PATTERN = /(?<![A-Za-z0-9_-])[A-Za-z0-9_-]{16,}(?![A-Za-z0-9_-])/g;
const KEY_PREFIXES = ['sk_', 'pk_', 'rk_', 'gsk_', 'ghp_', 'gho_', 'github_pat_', 'xoxb-', 'xoxp-', 'AIza', 'AKIA', 'ASIA'];

function isToken(text) {
  const hasLowercase = /[a-z]/.test(text);
  const hasUppercase = /[A-Z]/.test(text);
  const hasDigit = /\d/.test(text);
  if (!hasDigit || !(hasLowercase || hasUppercase)) return false;

  const mixedCase = hasLowercase && hasUppercase;
  const knownPrefix = KEY_PREFIXES.some((prefix) => text.startsWith(prefix));
  const hexLike = /^[0-9a-fA-F-]+$/.test(text);
  return mixedCase || knownPrefix || hexLike || text.length >= 32;
}

function protectedRanges(text) {
  const ranges = [];
  for (const match of text.matchAll(TOKEN_PATTERN)) {
    if (isToken(match[0])) {
      ranges.push([match.index, match.index + match[0].length]);
    }
  }
  // Keep date/time values intact while digit-based rules run.
  const datePattern = /\b\d{4}-\d{2}-\d{2}(?:[ T]\d{1,2}:\d{2})?\b/g;
  for (const match of text.matchAll(datePattern)) {
    ranges.push([match.index, match.index + match[0].length]);
  }
  return ranges;
}

function replaceAndCount(text, pattern, replacement, type, counts, protectSensitiveRanges, qualifies) {
  const ranges = protectSensitiveRanges ? protectedRanges(text) : [];
  return text.replace(pattern, (match, ...args) => {
    const offset = args[args.length - 2];
    if (qualifies && !qualifies(match)) return match;
    if (ranges.some(([start, end]) => offset >= start && offset < end)) {
      return match;
    }
    counts[type] = (counts[type] || 0) + 1;
    return replacement;
  });
}

function redactTextWithCounts(text) {
  const counts = {};
  let redacted = String(text == null ? '' : text);

  // Replace email addresses before matching digit-based patterns.
  redacted = replaceAndCount(redacted, /\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b/gi, '[REDACTED_EMAIL]', 'email', counts);
  // Mask card-like digit sequences before phone numbers.
  redacted = replaceAndCount(redacted, /(?<!\d)\d(?:[ -]?\d){12,18}(?!\d)/g, '[REDACTED_NUMBER]', 'number', counts, true);
  // Mask phone numbers with common separators and optional country prefix.
  redacted = replaceAndCount(redacted, /(?<![A-Za-z0-9])\+?(?:\(?\d\)?[ .-]?){9,11}\d(?![A-Za-z0-9])/g, '[REDACTED_PHONE]', 'phone', counts, true);
  // Mask any remaining long digit runs, but keep token-like strings intact for the token rule.
  redacted = replaceAndCount(redacted, /(?<!\d)\d{9,}(?!\d)/g, '[REDACTED_NUMBER]', 'number', counts, true);
  // Mask long mixed alphanumeric identifiers such as API keys and UUIDs.
  redacted = replaceAndCount(redacted, TOKEN_PATTERN, '[REDACTED_TOKEN]', 'token', counts, false, isToken);

  return { text: redacted, counts };
}

function redactText(text) {
  return redactTextWithCounts(text).text;
}

function redactIncident(json) {
  const input = json && typeof json === 'object' ? json : {};
  const counts = {};
  const result = {};
  for (const field of ['error_summary', 'specific_error', 'users_affected', 'minutes_since_start']) {
    const redacted = redactTextWithCounts(input[field]);
    result[field] = redacted.text;
    for (const [type, count] of Object.entries(redacted.counts)) {
      counts[type] = (counts[type] || 0) + count;
    }
  }
  result.redaction_count = Object.values(counts).reduce((total, count) => total + count, 0);
  result.redacted_types = Object.keys(counts).sort();
  return result;
}

if (typeof $input !== 'undefined') {
  return $input.all().map((item) => ({ json: redactIncident(item.json) }));
}
module.exports = { redactText, redactIncident };
