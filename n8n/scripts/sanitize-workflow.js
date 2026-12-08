const fs = require('node:fs');
const path = require('node:path');

const INCIDENT_INPUTS = {
  error_summary: 'Customers say checkout fails at the payment step. One customer, jane.doe@example.com, called from +91 98765 43210 and said her card 4111 1111 1111 1111 was charged twice.',
  specific_error: 'ERR_PAYMENT_DECLINED_402',
  users_affected: 'about 200 customers',
  minutes_since_start: '40',
};

const GOOGLE_SHEETS_CONFIG = {
  documentId: { __rl: true, mode: 'id', value: 'YOUR_GOOGLE_SHEET_ID' },
  sheetName: { __rl: true, mode: 'name', value: 'Team Directory' },
};

function setIncidentInputValues(node) {
  const assignments = node.parameters
    && node.parameters.assignments
    && node.parameters.assignments.assignments;
  if (!Array.isArray(assignments)) return;
  for (const assignment of assignments) {
    if (Object.hasOwn(INCIDENT_INPUTS, assignment.name)) {
      assignment.value = INCIDENT_INPUTS[assignment.name];
    }
  }
}

function sanitizeWorkflow(workflow) {
  if (!workflow || typeof workflow !== 'object' || Array.isArray(workflow)) {
    throw new TypeError('Workflow JSON must be an object.');
  }

  if (!Array.isArray(workflow.nodes)) {
    throw new TypeError('Workflow JSON must contain a nodes array.');
  }

  for (const node of workflow.nodes) {
    if (!node || typeof node !== 'object' || Array.isArray(node)) continue;
    delete node.credentials;

    if (node.type === 'n8n-nodes-base.googleSheets'
      || node.type === 'n8n-nodes-base.googleSheetsTool') {
      node.parameters = node.parameters && typeof node.parameters === 'object'
        ? node.parameters
        : {};
      node.parameters.documentId = { ...GOOGLE_SHEETS_CONFIG.documentId };
      node.parameters.sheetName = { ...GOOGLE_SHEETS_CONFIG.sheetName };
    }

    if (node.name === 'Incident input' && node.type === 'n8n-nodes-base.set') {
      setIncidentInputValues(node);
    }
  }

  if (workflow.meta && typeof workflow.meta === 'object' && !Array.isArray(workflow.meta)) {
    delete workflow.meta.instanceId;
    delete workflow.meta.templateCredsSetupCompleted;
    if (Object.keys(workflow.meta).length === 0) delete workflow.meta;
  }
  workflow.pinData = {};
  return workflow;
}

function verifyWorkflow(workflow) {
  const problems = [];
  const emailPattern = /[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}/gi;
  const tokenPatterns = [
    /gsk_[A-Za-z0-9]{20,}/g,
    /sk_live_[A-Za-z0-9]{10,}/g,
  ];

  function inspectString(value, valuePath, skipTokenPatterns) {
    if (value.includes('docs.google.com/spreadsheets/d/')) {
      problems.push(`${valuePath} contains a Google Sheets URL`);
    }
    if (value.includes('instanceId')) {
      problems.push(`${valuePath} contains "instanceId"`);
    }

    if (!skipTokenPatterns) {
      for (const pattern of tokenPatterns) {
        for (const match of value.matchAll(pattern)) {
          problems.push(`${valuePath} contains a forbidden token matching ${pattern}`);
        }
      }
    }

    for (const match of value.matchAll(emailPattern)) {
      const email = match[0];
      const normalizedEmail = email.toLowerCase();
      if (normalizedEmail !== 'jane.doe@example.com'
        && !normalizedEmail.endsWith('@shopnow.example')) {
        problems.push(`${valuePath} contains a disallowed email address "${email}"`);
      }
    }
  }

  function visit(value, valuePath, skipTokenPatterns = false) {
    if (typeof value === 'string') {
      inspectString(value, valuePath, skipTokenPatterns);
      return;
    }
    if (!value || typeof value !== 'object') return;

    if (Array.isArray(value)) {
      value.forEach((entry, index) => visit(entry, `${valuePath}[${index}]`));
      return;
    }

    const isCodeNode = value.type === 'n8n-nodes-base.code';
    for (const [key, child] of Object.entries(value)) {
      const childPath = valuePath ? `${valuePath}.${key}` : key;
      if (key === 'credentials') {
        problems.push(`${childPath} is a forbidden credentials key`);
      }
      inspectString(key, `${childPath} (key)`, false);

      if (isCodeNode && key === 'parameters' && child && typeof child === 'object') {
        if (Array.isArray(child)) {
          visit(child, childPath);
        } else {
          for (const [parameterName, parameterValue] of Object.entries(child)) {
            const parameterPath = `${childPath}.${parameterName}`;
            inspectString(parameterName, `${parameterPath} (key)`, false);
            visit(parameterValue, parameterPath, parameterName === 'jsCode');
          }
        }
      } else {
        visit(child, childPath);
      }
    }
  }

  visit(workflow, '');
  return problems;
}

function usageError() {
  return 'Usage: node scripts/sanitize-workflow.js <workflow.json> [--check]';
}

function main(args = process.argv.slice(2)) {
  const checkOnly = args.includes('--check');
  const fileArgs = args.filter((arg) => arg !== '--check');
  if (fileArgs.length !== 1 || args.some((arg) => arg.startsWith('--') && arg !== '--check')) {
    console.error(usageError());
    return 1;
  }

  const filename = fileArgs[0];
  let workflow;
  try {
    workflow = JSON.parse(fs.readFileSync(filename, 'utf8'));
    if (!checkOnly) sanitizeWorkflow(workflow);
  } catch (error) {
    console.error(`ERROR: could not ${checkOnly ? 'read' : 'sanitize'} ${filename}: ${error.message}`);
    return 1;
  }

  const problems = verifyWorkflow(workflow);
  if (problems.length) {
    console.error(`ERROR: ${filename} has ${problems.length} sanitization problem${problems.length === 1 ? '' : 's'}:`);
    for (const problem of problems) console.error(`- ${problem}`);
    return 1;
  }

  if (checkOnly) {
    console.log(`OK: ${path.basename(filename)} is sanitized.`);
    return 0;
  }

  try {
    fs.writeFileSync(filename, `${JSON.stringify(workflow, null, 2)}\n`, 'utf8');
  } catch (error) {
    console.error(`ERROR: could not write ${filename}: ${error.message}`);
    return 1;
  }
  console.log(`Sanitized ${path.basename(filename)}.`);
  return 0;
}

if (require.main === module) {
  process.exitCode = main();
}
module.exports = { sanitizeWorkflow, verifyWorkflow, main };
