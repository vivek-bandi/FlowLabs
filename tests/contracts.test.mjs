import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

function loadDocument(path) {
  return JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'));
}

const api = loadDocument('../docs/openapi.json');
const fixture = (name) => loadDocument('../docs/fixtures/payment/' + name);
const workflow = fixture('workflow.json');
const { nodes, edges } = workflow.definition;
const byId = (records, id) => {
  const record = records.find((item) => item.id === id);
  assert.ok(record, 'Missing ID ' + id);
  return record;
};
const names = ['approval', 'decline', 'forced-failure'];
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

test('the core API has unique operations and resolvable local references', () => {
  assert.equal(api.openapi, '3.1.0');
  assert.deepEqual(api.servers, [{ url: '/api/v1' }]);

  function visit(value) {
    if (!value || typeof value !== 'object') return;
    if (value.$ref) {
      assert.match(value.$ref, /^#\/components\/(schemas|responses)\//);
      const resolved = value.$ref.slice(2).split('/').reduce((obj, key) => obj?.[key], api);
      assert.ok(resolved, 'Unresolved ' + value.$ref);
    }
    Object.values(value).forEach(visit);
  }
  visit(api);

  const operations = Object.values(api.paths).flatMap((path) =>
    Object.entries(path).filter(([method]) => method !== 'parameters').map(([, op]) => op.operationId)
  );
  assert.equal(new Set(operations).size, operations.length);
  for (const expected of ['listWorkflows', 'createWorkflow', 'getWorkflow', 'saveWorkflow',
    'validateDefinition', 'submitRun', 'getRun']) {
    assert.ok(operations.includes(expected), expected);
  }
});

test('new runs and retries share a response shape and conflicts have a contract', () => {
  const submit = api.paths['/workflows/{id}/runs'].post;
  assert.equal(submit.requestBody.content['application/json'].schema.$ref, '#/components/schemas/RunRequest');
  for (const status of [200, 201]) {
    assert.equal(submit.responses[status].content['application/json'].schema.$ref, '#/components/schemas/Run');
  }
  for (const status of [400, 404, 409, 413, 422, 500]) assert.ok(submit.responses[status]);
  assert.deepEqual(api.components.schemas.RunRequest.required, ['runId', 'expectedRevision', 'input']);
});

test('the saved payment graph has stable IDs and exactly the declared ports', () => {
  assert.match(workflow.id, uuid);
  assert.equal(workflow.revision, 1);
  assert.equal(workflow.definition.schemaVersion, 1);
  assert.equal(new Set(nodes.map((node) => node.id)).size, nodes.length);
  assert.equal(new Set(edges.map((edge) => edge.id)).size, edges.length);
  for (const edge of edges) {
    byId(nodes, edge.source);
    byId(nodes, edge.target);
  }
  const ports = { start: ['next'], action: ['next'], condition: ['false', 'true'], end: [] };
  for (const node of nodes) {
    const actual = edges.filter((edge) => edge.source === node.id).map((edge) => edge.sourcePort);
    assert.deepEqual(actual.sort(), ports[node.type]);
    assert.ok(Number.isFinite(node.position.x) && Number.isFinite(node.position.y));
  }
  assert.deepEqual(byId(nodes, 'authorize').config, {
    durationMs: 120, outcome: 'succeeded', output: { approved: true }
  });
  assert.deepEqual(byId(nodes, 'decision').config, {
    source: { kind: 'action', nodeId: 'authorize' }, field: 'approved', operator: 'eq', literal: true
  });
});

test('the three scenarios identify separate requests and the exact saved revision', () => {
  const runIds = new Set();
  for (const name of names) {
    const scenario = fixture(name + '.json');
    assert.equal(scenario.workflowId, workflow.id);
    assert.equal(scenario.expectedTrace, name + '.trace.json');
    assert.match(scenario.request.runId, uuid);
    runIds.add(scenario.request.runId);
    assert.deepEqual(scenario.request.input, { orderId: 'order-001', amountMinor: 4200 });
    assert.equal(scenario.request.expectedRevision, name === 'decline' ? 2 : 1);
    assert.equal(scenario.request.failActionId, name === 'forced-failure' ? 'authorize' : undefined);
    assert.deepEqual(scenario.savedEdit, name === 'decline'
      ? { nodeId: 'authorize', output: { approved: false } }
      : undefined);
  }
  assert.equal(runIds.size, names.length);
});

for (const name of names) {
  test(name + ' records the expected visits, selected edges and virtual time', () => {
    const scenario = fixture(name + '.json');
    const { trace, engineVersion, status, virtualDurationMs } = fixture(scenario.expectedTrace);
    const failed = name === 'forced-failure';
    const approved = name === 'approval';
    const expectedPath = ['start', 'authorize'];
    if (!failed) expectedPath.push('decision', approved ? 'approved' : 'declined');

    assert.equal(engineVersion, '1');
    assert.equal(status, failed ? 'failed' : 'succeeded');
    assert.equal(virtualDurationMs, 120);
    assert.equal(trace.length, 2 + 2 * expectedPath.length);
    assert.deepEqual(trace[0], { seq: 0, atMs: 0, type: 'run_started' });
    assert.deepEqual(trace.at(-1), {
      seq: trace.length - 1, atMs: virtualDurationMs, type: 'run_finished', status
    });
    let clock = 0;
    for (const [index, nodeId] of expectedPath.entries()) {
      const seq = 1 + index * 2;
      assert.deepEqual(trace[seq], { seq, atMs: clock, type: 'node_entered', nodeId });
      const node = byId(nodes, nodeId);
      const result = trace[seq + 1];
      const duration = node.config.durationMs ?? 0;
      clock += duration;
      const expected = { seq: seq + 1, atMs: clock, type: 'node_completed', nodeId, durationMs: duration };
      if (nodeId === 'authorize' && failed) {
        expected.type = 'node_failed';
        expected.error = { code: 'FORCED_ACTION_FAILURE', message: 'Action failure forced for this run.' };
      } else {
        if (nodeId === 'authorize') expected.output = scenario.savedEdit?.output ?? node.config.output;
        if (nodeId === 'decision') {
          expected.decision = { ...node.config, observed: approved, result: approved };
        }
        if (index + 1 < expectedPath.length) {
          const edge = byId(edges, result.edgeId);
          assert.equal(edge.source, nodeId);
          assert.equal(edge.sourcePort, node.type === 'condition' ? String(approved) : 'next');
          assert.equal(edge.target, expectedPath[index + 1]);
          expected.edgeId = edge.id;
        }
      }
      assert.deepEqual(result, expected);
    }
    assert.equal(clock, virtualDurationMs);
  });
}
