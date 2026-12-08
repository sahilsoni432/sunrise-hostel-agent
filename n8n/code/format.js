function displayValue(value) {
  return String(value == null ? '' : value);
}

function formatAnswer(validated) {
  const incident = validated && validated.incident ? validated.incident : {};
  const decision = validated && validated.decision ? validated.decision : {};
  const checks = Array.isArray(validated && validated.checks) ? validated.checks : [];
  const corrections = Array.isArray(validated && validated.corrections) ? validated.corrections : [];
  const passedCount = checks.filter((check) => check.passed).length;
  const totalChecks = checks.length;
  const urgencyReason = displayValue(incident.urgency_reason);
  const startedText = urgencyReason.startsWith('started')
    ? urgencyReason.split('->')[0].trim()
    : '';
  const urgencyLine = `Severity: ${displayValue(decision.severity).toUpperCase()} | Urgency: ${displayValue(incident.urgency).toUpperCase()}${startedText ? ` (${startedText})` : ''}`;
  const additionalTeam = displayValue(decision.additional_team).trim();
  const alsoInvolve = !additionalTeam || additionalTeam.toLowerCase() === 'none'
    ? 'none'
    : `${additionalTeam} (${displayValue(decision.additional_team_contact)}, ${displayValue(decision.additional_team_channel)})`;

  let checksLine;
  if (corrections.length) {
    const correctionCount = corrections.length;
    const correctionNoun = correctionCount === 1 ? 'correction' : 'corrections';
    checksLine = `Checks: ${passedCount} of ${totalChecks} passed; ${correctionCount} ${correctionNoun} made: ${corrections[0]}`;
  } else if (validated && validated.validation_status === 'passed_with_warning') {
    const failedCheck = checks.find((check) => !check.passed);
    checksLine = `Checks: ${passedCount} of ${totalChecks} passed; warning: ${failedCheck ? failedCheck.detail : 'validation warning'}`;
  } else {
    checksLine = `Checks: ${passedCount} of ${totalChecks} passed`;
  }

  const lines = [
    'INCIDENT ROUTING RECOMMENDATION',
    urgencyLine,
    `Team to contact: ${displayValue(decision.team)}`,
    `  On-call contact: ${displayValue(decision.on_call_contact)}`,
    `  Escalation channel: ${displayValue(decision.escalation_channel)}`,
    `Also involve: ${alsoInvolve}`,
    `Why this team: ${displayValue(decision.why_this_team)}`,
    `Do this first: ${displayValue(decision.first_action)}`,
    `Tell customers: "${displayValue(decision.customer_message)}"`,
    checksLine,
  ];

  if (validated && validated.validation_status === 'needs_review') {
    lines.unshift('NEEDS HUMAN REVIEW: the suggested team is not in the Team Directory.');
  }

  return { ...validated, final_answer: lines.join('\n') };
}

if (typeof $input !== 'undefined') {
  return $input.all().map((item) => ({ json: formatAnswer(item.json) }));
}
module.exports = { formatAnswer };
