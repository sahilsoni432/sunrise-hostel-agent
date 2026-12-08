function estimateUsers(text) {
  const source = String(text == null ? '' : text);
  // Prefer the first numeric value, including comma groups and k shorthand.
  const numberMatch = source.match(/\b(\d[\d,]*(?:\.\d+)?)\s*(k)?\b/i);
  if (numberMatch) {
    const value = Number(numberMatch[1].replace(/,/g, ''));
    return value * (numberMatch[2] ? 1000 : 1);
  }

  // Use the specified representative counts when no number is present.
  const rules = [
    [/\b(?:a\s+)?few\s+hundreds?\b/i, 300],
    [/\bseveral\s+hundreds?\b/i, 300],
    [/\b(?:a\s+)?few\s+thousands?\b/i, 3000],
    [/\b(one|a customer|single)\b/i, 1],
    [/\b(a few|few|couple)\b/i, 5],
    [/\b(some|several|dozens)\b/i, 30],
    [/\b(many|lots|hundreds)\b/i, 200],
    [/\b(thousands|most|all|everyone|every customer)\b/i, 1000],
  ];
  for (const [pattern, estimate] of rules) {
    if (pattern.test(source)) return estimate;
  }
  return null;
}

function parseMinutes(text) {
  const source = String(text == null ? '' : text);
  if (/\bhalf\s+an?\s+hour\b/i.test(source)) return 30;
  if (/\ban\s+hour\b/i.test(source)) return 60;

  const compactDurationMatch = source.match(/\b(\d[\d,]*(?:\.\d+)?)h(\d[\d,]*(?:\.\d+)?)\b/i);
  if (compactDurationMatch) {
    return Number(compactDurationMatch[1].replace(/,/g, '')) * 60
      + Number(compactDurationMatch[2].replace(/,/g, ''));
  }

  const durationMatch = source.match(/\b(\d[\d,]*(?:\.\d+)?)\s*(hours?|hrs?|h)(?:\s*(?:and\s*)?(\d[\d,]*(?:\.\d+)?)\s*(minutes?|mins?|m))?/i);
  if (durationMatch) {
    const hours = Number(durationMatch[1].replace(/,/g, ''));
    const minutes = durationMatch[3] ? Number(durationMatch[3].replace(/,/g, '')) : 0;
    return hours * 60 + minutes;
  }

  const minuteMatch = source.match(/\b(\d[\d,]*(?:\.\d+)?)\s*(minutes?|mins?|m)\b/i);
  if (minuteMatch) return Number(minuteMatch[1].replace(/,/g, ''));
  // A clock value is not a duration, even when preceded by "since".
  if (/\b(?:[01]?\d|2[0-3]):[0-5]\d\b/.test(source)) return null;

  const numberMatch = source.match(/\b(\d[\d,]*(?:\.\d+)?)/);
  if (!numberMatch) return null;
  return Number(numberMatch[1].replace(/,/g, ''));
}

function severityHint(json) {
  const input = json && typeof json === 'object' ? json : {};
  const usersText = String(input.users_affected == null ? '' : input.users_affected);
  const users = estimateUsers(usersText);
  // Map estimated impact to a base severity before considering critical signals.
  let level = users == null ? 'medium' : users < 50 ? 'low' : users < 500 ? 'medium' : 'high';
  const baseLevel = level;
  const reason = users == null ? 'user impact unknown' : `~${users} users (from "${usersText}")`;
  const incidentText = `${input.error_summary || ''} ${input.specific_error || ''}`;
  const signal = incidentText.match(/\b(payment|checkout|charged|refund|card|outage)\b|\bsite\s+down\b|\bnot\s+loading\b|\b(?:http|error|status)\s+(?:500|503)\b|\b(?:500|503)\s+error\b|\bservice\s+unavailable\b|\binternal\s+server\s+error\b/i);

  // Critical payment or availability signals raise one level, capped at high.
  if (signal && level !== 'high') {
    level = level === 'low' ? 'medium' : 'high';
    return { level, reason: `${reason} -> ${baseLevel}; mentions ${signal[0].toLowerCase()} -> raised to ${level}` };
  }
  if (signal) {
    return { level, reason: `${reason} -> ${baseLevel}; mentions ${signal[0].toLowerCase()} -> remains high (maximum)` };
  }
  return { level, reason: `${reason} -> ${level}` };
}

function urgency(json) {
  const input = json && typeof json === 'object' ? json : {};
  const minutesText = String(input.minutes_since_start == null ? '' : input.minutes_since_start);
  const minutes = parseMinutes(minutesText);
  // Classify elapsed time into new, ongoing, or prolonged response urgency.
  const level = minutes == null ? 'ongoing' : minutes < 15 ? 'new' : minutes < 60 ? 'ongoing' : 'prolonged';
  const reason = minutes == null ? 'unknown start time -> ongoing' : `started ${minutes} minutes ago -> ${level}`;
  return { level, reason };
}

function enrichIncident(json) {
  const input = json && typeof json === 'object' ? json : {};
  const severity = severityHint(input);
  const incidentUrgency = urgency(input);
  return {
    ...input,
    users_affected_estimate: estimateUsers(input.users_affected),
    minutes_since_start_number: parseMinutes(input.minutes_since_start),
    severity_hint: severity.level,
    severity_reason: severity.reason,
    urgency: incidentUrgency.level,
    urgency_reason: incidentUrgency.reason,
  };
}

if (typeof $input !== 'undefined') {
  return $input.all().map((item) => ({ json: enrichIncident(item.json) }));
}
module.exports = { estimateUsers, parseMinutes, severityHint, urgency, enrichIncident };
