import { readFileSync } from 'node:fs';
import { URL, fileURLToPath } from 'node:url';
import assert from 'node:assert/strict';
/* global console */
import Ajv2020 from '@redocly/ajv/dist/2020.js';
import addFormats from 'ajv-formats';
import { createConfig, lint, parseYaml } from '@redocly/openapi-core';

const specPath = fileURLToPath(new URL('../../docs/architecture/openapi.yaml', import.meta.url));
const config = await createConfig({ rules: {
  struct: 'error',
  'no-unresolved-refs': 'error',
  'operation-operationId': 'error',
  'operation-operationId-unique': 'error',
  'operation-parameters-unique': 'error',
  'security-defined': 'error',
  'path-parameters-defined': 'error',
  'no-identical-paths': 'error',
}});
const problems = await lint({ ref: specPath, config });
for (const issue of problems) {
  console.error(issue.ruleId, issue.message, issue.location.map(location => location.pointer).join(', '));
}
assert.equal(problems.length, 0, 'OpenAPI semantic validation');
const document = parseYaml(readFileSync(specPath, 'utf8'));
assert.equal(document.openapi, '3.1.0');
// Validate examples against the original JSON Schema 2020-12 dialect.
// The Redocly example rule incorrectly rejects properties in if/then subschemas.
const ajv = new Ajv2020({ strict: false, allErrors: true });
addFormats(ajv);
const schemaId = 'https://anvaya.example/openapi';
ajv.addSchema({ $id: schemaId, components: document.components });
let exampleCount = 0;
function validateExample(schema, value, location) {
  const validate = ajv.compile({ ...schema });
  assert(validate(value), `Invalid example at ${location}: ${ajv.errorsText(validate.errors)}`);
  exampleCount++;
}
// Resolve relative JSON pointers against a stable root while preserving schema keywords.
function absoluteRefs(node) {
  if (Array.isArray(node)) return node.map(absoluteRefs);
  if (node && typeof node === 'object') return Object.fromEntries(Object.entries(node)
    .map(([key, value]) => [key, key === '$ref' && typeof value === 'string' && value.startsWith('#')
      ? schemaId + value : absoluteRefs(value)]));
  return node;
}
function visit(node, path = '') {
  if (!node || typeof node !== 'object') return;
  if (node.schema) {
    ajv.compile(absoluteRefs(node.schema));
    if (Object.hasOwn(node, 'example')) validateExample(absoluteRefs(node.schema), node.example, path);
    if (node.examples && !Array.isArray(node.examples)) {
      for (const [name, example] of Object.entries(node.examples)) {
        if (Object.hasOwn(example, 'value')) validateExample(absoluteRefs(node.schema), example.value, path + '/' + name);
      }
    }
  }
  for (const [key, value] of Object.entries(node)) visit(value, path + '/' + key);
}
for (const [name, schema] of Object.entries(document.components.schemas)) {
  ajv.compile(absoluteRefs(schema));
  for (const example of schema.examples ?? []) validateExample(absoluteRefs(schema), example, name);
}
visit(document.paths);
visit(document.components.responses);
visit(document.components.parameters);
visit(document.components.headers);
console.log(`${exampleCount} schema/media examples validated with JSON Schema 2020-12.`);
const operations = Object.entries(document.paths).flatMap(([path, item]) =>
  Object.entries(item).filter(([method]) => ['get', 'post', 'put', 'delete', 'patch', 'head', 'options', 'trace'].includes(method))
    .map(([method, operation]) => ({ id: operation.operationId, method: method.toUpperCase(), path: '/api/v1' + path })));
assert.equal(operations.length, 38);
const manifest = JSON.parse(readFileSync(new URL('./api-operations.json', import.meta.url), 'utf8'));
assert.deepEqual(manifest.map(({ id, method, path }) => ({ id, method, path })), operations);
assert(manifest.every(operation => typeof operation.implemented === 'boolean'));
assert(manifest.every(operation => operation.coverage === undefined ||
  (operation.implemented && operation.coverage === 'draft-only' && ['listCollections', 'getCollection'].includes(operation.id))));
const partial = manifest.filter(operation => operation.coverage === 'draft-only').length;
const complete = manifest.filter(operation => operation.implemented && !operation.coverage).length;
console.log(`OpenAPI 3.1 validated. ${operations.length} approved operations, ${complete} complete, ${partial} draft-only.`);
