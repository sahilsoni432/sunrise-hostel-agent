const INCIDENT_FIELDS = [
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
];
const LOOKALIKE_DASHES = /[\u2010\u2011\u2012\u2013\u2014\u2015\u2212]/g;
const LOOKALIKE_SPACES = /[\u00A0\u2007\u2009\u202F]/g;

function normalizeDecisionText(text) {
  return text.replace(LOOKALIKE_DASHES, '-').replace(LOOKALIKE_SPACES, ' ').trim();
}

function normalizeDecisionFields(decision) {
  return Object.fromEntries(Object.entries(decision).map(([field, value]) => [
    field,
    typeof value === 'string' ? normalizeDecisionText(value) : value,
  ]));
}

function normalizeTeamName(name) {
  return String(name == null ? '' : name).trim().toLowerCase();
}

function findTeam(teams, name) {
  const normalizedName = normalizeTeamName(name);
  return (Array.isArray(teams) ? teams : []).find((team) =>
    normalizeTeamName(team && team.team) === normalizedName
  );
}

function displayValue(value) {
  return String(value == null ? '' : value);
}

function makeCheck(name, passed, detail) {
  return { name, passed, detail };
}

function correctionForField(decision, field, expected) {
  if (decision[field] === expected) return null;
  const original = displayValue(decision[field]);
  decision[field] = expected;
  return `${field} changed from "${original}" to "${displayValue(expected)}" (taken from the Team Directory)`;
}

function actionTemplate(severity, decision) {
  if (severity === 'high') {
    return `Contact ${displayValue(decision.on_call_contact)} now and post the incident in ${displayValue(decision.escalation_channel)}.`;
  }
  if (severity === 'medium') {
    return `Post the incident in ${displayValue(decision.escalation_channel)} and contact ${displayValue(decision.on_call_contact)} if no one acknowledges it within 15 minutes.`;
  }
  return `Log a ticket for the ${displayValue(decision.team)} team and post a short note in ${displayValue(decision.escalation_channel)}.`;
}

function customerMessageTemplate(urgency) {
  if (urgency === 'new') {
    return 'We are aware of the issue and our team is looking into it now. We will share an update soon.';
  }
  if (urgency === 'prolonged') {
    return 'We are sorry this is taking longer than expected. Our team is still working on it and we will share the next update within 30 minutes.';
  }
  return 'Our team is working on the issue right now. We will share the next update within 30 minutes.';
}

function validateDecision({ decision, incident, teams }) {
  const sourceDecision = decision && typeof decision === 'object' ? decision : {};
  const sourceIncident = incident && typeof incident === 'object' ? incident : {};
  const correctedDecision = normalizeDecisionFields(sourceDecision);
  const corrections = [];
  const checks = [];
  const primaryTeam = findTeam(teams, correctedDecision.team);

  if (primaryTeam) correctedDecision.team = primaryTeam.team;
  checks.push(makeCheck(
    'team_in_directory',
    Boolean(primaryTeam),
    primaryTeam
      ? `team "${displayValue(correctedDecision.team).trim()}" is in the Team Directory`
      : `team "${displayValue(correctedDecision.team)}" is not in the Team Directory`
  ));

  if (primaryTeam) {
    const contactCorrections = [
      correctionForField(correctedDecision, 'on_call_contact', primaryTeam.on_call_contact),
      correctionForField(correctedDecision, 'escalation_channel', primaryTeam.escalation_channel),
    ].filter(Boolean);
    if (contactCorrections.length) corrections.push(...contactCorrections);
    checks.push(makeCheck(
      'contact_from_sheet',
      contactCorrections.length === 0,
      contactCorrections.length
        ? contactCorrections.join('; ')
        : 'on_call_contact and escalation_channel match the Team Directory'
    ));
  } else {
    checks.push(makeCheck(
      'contact_from_sheet',
      false,
      'cannot verify contact details because the suggested team is not in the Team Directory'
    ));
  }

  const additionalName = normalizeTeamName(correctedDecision.additional_team);
  if (additionalName === 'none') {
    correctedDecision.additional_team_contact = 'none';
    correctedDecision.additional_team_channel = 'none';
    checks.push(makeCheck('additional_team_valid', true, 'no additional team was requested'));
  } else {
    const additionalTeam = findTeam(teams, correctedDecision.additional_team);
    if (!additionalTeam) {
      const originalTeam = displayValue(correctedDecision.additional_team);
      correctedDecision.additional_team = 'none';
      correctedDecision.additional_team_contact = 'none';
      correctedDecision.additional_team_channel = 'none';
      const correction = `additional team "${originalTeam}" is not in the Team Directory; set additional_team, additional_team_contact, and additional_team_channel to "none"`;
      corrections.push(correction);
      checks.push(makeCheck('additional_team_valid', false, correction));
    } else {
      correctedDecision.additional_team = additionalTeam.team;
      const additionalCorrections = [
        correctionForField(correctedDecision, 'additional_team_contact', additionalTeam.on_call_contact),
        correctionForField(correctedDecision, 'additional_team_channel', additionalTeam.escalation_channel),
      ].filter(Boolean);
      if (additionalCorrections.length) corrections.push(...additionalCorrections);
      checks.push(makeCheck(
        'additional_team_valid',
        additionalCorrections.length === 0,
        additionalCorrections.length
          ? additionalCorrections.join('; ')
          : `additional team "${displayValue(correctedDecision.additional_team).trim()}" is in the Team Directory`
      ));
    }
  }

  const validSeverities = ['low', 'medium', 'high'];
  if (!validSeverities.includes(correctedDecision.severity)) {
    const originalSeverity = displayValue(correctedDecision.severity);
    correctedDecision.severity = sourceIncident.severity_hint;
    const correction = `severity changed from "${originalSeverity}" to "${displayValue(sourceIncident.severity_hint)}" (using incident severity_hint)`;
    corrections.push(correction);
    checks.push(makeCheck('severity_consistent', false, correction));
  } else if (correctedDecision.severity !== sourceIncident.severity_hint) {
    checks.push(makeCheck(
      'severity_consistent',
      false,
      `agent changed severity from ${displayValue(sourceIncident.severity_hint)} to ${displayValue(correctedDecision.severity)}`
    ));
  } else {
    checks.push(makeCheck('severity_consistent', true, 'severity matches the incident severity_hint'));
  }

  const action = displayValue(correctedDecision.first_action);
  const channel = displayValue(correctedDecision.escalation_channel);
  const contact = displayValue(correctedDecision.on_call_contact);
  let actionFits = false;
  if (correctedDecision.severity === 'high') {
    const mentionsOnCall = (contact && action.toLowerCase().includes(contact.toLowerCase()))
      || /\bon-?call\b/i.test(action);
    actionFits = Boolean(mentionsOnCall)
      && /\b(now|immediately)\b/i.test(action)
      && Boolean(channel && action.toLowerCase().includes(channel.toLowerCase()));
  } else if (correctedDecision.severity === 'medium') {
    actionFits = Boolean(channel && action.toLowerCase().includes(channel.toLowerCase()));
  } else {
    actionFits = /\bticket\b/i.test(action);
  }
  if (!actionFits) {
    correctedDecision.first_action = actionTemplate(correctedDecision.severity, correctedDecision);
    corrections.push(`first_action changed to the ${displayValue(correctedDecision.severity)}-severity template`);
  }
  checks.push(makeCheck(
    'first_action_fits_severity',
    actionFits,
    actionFits
      ? `first_action fits ${displayValue(correctedDecision.severity)} severity`
      : `first_action does not fit ${displayValue(correctedDecision.severity)} severity`
  ));

  const customerMessage = displayValue(correctedDecision.customer_message);
  const urgency = sourceIncident.urgency;
  const lowerMessage = customerMessage.toLowerCase();
  let toneMatches = false;
  if (urgency === 'new') {
    toneMatches = lowerMessage.includes('aware') || lowerMessage.includes('looking into');
  } else if (urgency === 'prolonged') {
    toneMatches = (lowerMessage.includes('sorry') || lowerMessage.includes('apolog'))
      && lowerMessage.includes('update');
  } else {
    toneMatches = lowerMessage.includes('update');
  }
  if (!toneMatches) {
    correctedDecision.customer_message = customerMessageTemplate(urgency);
    corrections.push(`customer_message changed to the ${displayValue(urgency || 'ongoing')}-urgency template`);
  }
  checks.push(makeCheck(
    'tone_matches_urgency',
    toneMatches,
    toneMatches
      ? `customer_message matches ${displayValue(urgency || 'ongoing')} urgency`
      : `customer_message does not match ${displayValue(urgency || 'ongoing')} urgency`
  ));

  const containsRedactedText = (value) => /\[REDACTED/i.test(displayValue(value));
  const redactedTextFound = containsRedactedText(correctedDecision.first_action)
    || containsRedactedText(correctedDecision.customer_message);
  if (redactedTextFound) {
    if (containsRedactedText(correctedDecision.first_action)) {
      correctedDecision.first_action = actionTemplate(correctedDecision.severity, correctedDecision);
      corrections.push('first_action replaced with its template because it contained redacted text');
    }
    if (containsRedactedText(correctedDecision.customer_message)) {
      correctedDecision.customer_message = customerMessageTemplate(urgency);
      corrections.push('customer_message replaced with its template because it contained redacted text');
    }
  }
  checks.push(makeCheck(
    'no_redacted_text',
    !redactedTextFound,
    redactedTextFound
      ? 'first_action or customer_message contained redacted text'
      : 'first_action and customer_message contain no redacted text'
  ));

  const teamNeedsReview = !primaryTeam;
  const validationStatus = teamNeedsReview
    ? 'needs_review'
    : corrections.length
      ? 'corrected'
      : checks.some((check) => !check.passed)
        ? 'passed_with_warning'
        : 'passed';
  const validatedIncident = Object.fromEntries(
    INCIDENT_FIELDS.map((field) => [field, sourceIncident[field]])
  );

  return {
    incident: validatedIncident,
    decision: correctedDecision,
    checks,
    corrections,
    validation_status: validationStatus,
  };
}

if (typeof $input !== 'undefined') {
  const teams = $input.all().map((item) => item.json);
  const decision = $('Incident Routing Agent').first().json.output;
  const incident = $('Enrich: severity and urgency').first().json;
  return [{ json: validateDecision({ decision, incident, teams }) }];
}
module.exports = { validateDecision, normalizeTeamName, findTeam };
