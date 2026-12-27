'use strict';
// Run from any working directory, including PowerShell (no shell glob expansion).
const fs = require('node:fs');
const path = require('node:path');
const {spawnSync} = require('node:child_process');
const {Script} = require('node:vm');

const root = path.join(__dirname, '..');
const assets = path.join(root, 'app/src/main/assets');
const files = fs.readdirSync(assets).filter(name => name.endsWith('.js')).sort();
const tests = fs.readdirSync(__dirname).filter(name => name.endsWith('_test.cjs')).sort();
if (!files.length || !tests.length) throw new Error('Missing web assets or tests');
for (const name of files) {
    new Script(fs.readFileSync(path.join(assets, name), 'utf8'), {filename: name});
}
console.log('Syntax OK:', files.join(', '));

const reports = 'app/build/reports/web';
fs.mkdirSync(path.join(root, reports), {recursive: true});
const result = spawnSync(process.execPath, [
    '--test', '--test-reporter=spec', '--test-reporter-destination=stdout',
    '--test-reporter=junit', '--test-reporter-destination=' + reports + '/junit.xml',
    ...tests.map(name => 'scripts/' + name)
], {cwd: root, stdio: 'inherit'});
if (result.error) throw result.error;
process.exitCode = result.status ?? 1;
