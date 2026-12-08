const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { sanitizeWorkflow, verifyWorkflow } = require('./sanitize-workflow.js');

const EXPECTED_INPUTS = {
  error_summary: 'Customers say checkout fails at the payment step. One customer, jane.doe@example.com, called from +91 98765 43210 and said her card 4111 1111 1111 1111 was charged twice.',
  specific_error: 'ERR_PAYMENT_DECLINED_402',
  users_affected: 'about 200 customers',
  minutes_since_start: '40',
};

function fakeWorkflow() {
  return {
    nodes: [
      {
        type: 'n8n-nodes-base.set',
        name: 'Incident input',
        credentials: { token: 'remove-me' },
        parameters: {
          assignments: {
            assignments: Object.entries(EXPECTED_INPUTS).map(([name], index) => ({
              id: `field-${index}`,
              name,
              value: `old-${name}`,
              type: 'string',
            })),
          },
        },
      },
      {
        type: 'n8n-nodes-base.googleSheets',
        name: 'Sheets node',
        credentials: { token: 'remove-me' },
        parameters: {
          documentId: { value: 'old-id', mode: 'list' },
          sheetName: { value: 'old-sheet', mode: 'list' },
        },
      },
      {
        type: 'n8n-nodes-base.googleSheetsTool',
        name: 'Sheets tool',
        credentials: { token: 'remove-me' },
        parameters: { approvedContact: 'payments-oncall@shopnow.example' },
      },
      {
        type: 'n8n-nodes-base.code',
        name: 'Code node',
        credentials: { token: 'remove-me' },
        parameters: {
          jsCode: 'const gsk = "gsk_abcdefghijklmnopqrst"; const stripe = "sk_live_abcdefghij";',
        },
      },
    ],
    meta: {
      instanceId: 'remove-instance',
      templateCredsSetupCompleted: true,
    },
    pinData: { old: [{ json: { value: true } }] },
  };
}

function withTemporaryFile(contents, callback) {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'n8n-sanitize-test-'));
  const filename = path.join(directory, 'workflow.json');
  fs.writeFileSync(filename, contents, 'utf8');
  try {
    return callback(filename);
  } finally {
    fs.rmSync(directory, { recursive: true, force: true });
  }
}

test('sanitizes node credentials, Sheets references, metadata, pin data, and incident values', () => {
  const workflow = fakeWorkflow();
  const originalCode = workflow.nodes[3].parameters.jsCode;
  const originalAssignments = workflow.nodes[0].parameters.assignments.assignments.map((item) => ({
    id: item.id,
    name: item.name,
    type: item.type,
  }));

  sanitizeWorkflow(workflow);

  assert.ok(workflow.nodes.every((node) => !Object.hasOwn(node, 'credentials')));
  for (const node of workflow.nodes.filter((item) =>
    item.type === 'n8n-nodes-base.googleSheets'
      || item.type === 'n8n-nodes-base.googleSheetsTool')) {
    assert.deepEqual(node.parameters.documentId, {
      __rl: true,
      mode: 'id',
      value: 'YOUR_GOOGLE_SHEET_ID',
    });
    assert.deepEqual(node.parameters.sheetName, {
      __rl: true,
      mode: 'name',
      value: 'Team Directory',
    });
  }
  assert.equal(Object.hasOwn(workflow, 'meta'), false);
  assert.deepEqual(workflow.pinData, {});

  const assignments = workflow.nodes[0].parameters.assignments.assignments;
  assert.deepEqual(assignments.map(({ name, value }) => [name, value]), Object.entries(EXPECTED_INPUTS));
  assert.deepEqual(assignments.map(({ id, name, type }) => ({ id, name, type })), originalAssignments);
  assert.equal(workflow.nodes[3].parameters.jsCode, originalCode);
  assert.deepEqual(verifyWorkflow(workflow), []);
});

test('removes only requested meta fields and preserves other metadata', () => {
  const workflow = fakeWorkflow();
  workflow.meta.keep = 'preserve';
  sanitizeWorkflow(workflow);
  assert.deepEqual(workflow.meta, { keep: 'preserve' });
});

test('--check reports every violation and leaves the file unchanged', () => {
  const scriptPath = path.join(__dirname, 'sanitize-workflow.js');
  const invalidWorkflow = {
    nodes: [{
      type: 'n8n-nodes-base.other',
      name: 'Unsafe node',
      credentials: { api: 'secret' },
      parameters: {
        value: 'https://docs.google.com/spreadsheets/d/sheet-id sk_live_abcdefghij gsk_abcdefghijklmnopqrst user@other.example',
        instance: 'instanceId',
      },
    }],
  };
  const original = `${JSON.stringify(invalidWorkflow, null, 2)}\n`;

  withTemporaryFile(original, (filename) => {
    const result = spawnSync(process.execPath, [scriptPath, filename, '--check'], { encoding: 'utf8' });
    assert.equal(result.status, 1);
    assert.match(result.stderr, /credentials key/);
    assert.match(result.stderr, /Google Sheets URL/);
    assert.match(result.stderr, /instanceId/);
    assert.match(result.stderr, /gsk_/);
    assert.match(result.stderr, /sk_live_/);
    assert.match(result.stderr, /user@other\.example/);
    assert.equal(fs.readFileSync(filename, 'utf8'), original);
  });
});

test('allows the two approved emails and ignores key-like text in Code jsCode', () => {
  const workflow = fakeWorkflow();
  workflow.nodes[0].parameters.assignments.assignments[0].value = EXPECTED_INPUTS.error_summary;
  sanitizeWorkflow(workflow);
  assert.deepEqual(verifyWorkflow(workflow), []);
});
