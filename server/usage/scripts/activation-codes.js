#!/usr/bin/env node
// Owner tool for activation codes (#120, docs/ACTIVATION_CODES.md). Runs on the owner's machine;
// the private key never goes to the Worker, the repository or CI.
//
//   node scripts/activation-codes.js keygen --key-id 1 --out <private.pem>
//   node scripts/activation-codes.js issue --key <private.pem> --key-id 1 --ledger <ledger.json> --count 500 --out <codes.csv>
//   node scripts/activation-codes.js verify --key-id 1 --public <SPKI base64> <code>
//   node scripts/activation-codes.js pool-sql --key-id 1 --codes <codes.csv> --out <pool.sql>
import {generateKeyPairSync, createPrivateKey, createPublicKey} from 'node:crypto';
import {closeSync, existsSync, fsyncSync, linkSync, mkdirSync, mkdtempSync, openSync, readFileSync, realpathSync,
  renameSync, rmSync, statSync, writeFileSync} from 'node:fs';
import {basename, dirname, join, resolve} from 'node:path';
import {parseArgs} from 'node:util';
import {decode, readPayload, signCode, verifyCode} from '../src/activation-code.js';

const [command, ...rest] = process.argv.slice(2);
const {values, positionals} = parseArgs({args:rest, allowPositionals:true, options:{
  'key-id':{type:'string'}, out:{type:'string'}, key:{type:'string'}, ledger:{type:'string'},
  count:{type:'string'}, public:{type:'string'}, codes:{type:'string'}, init:{type:'boolean', default:false},
}});
const keyId = Number(values['key-id']);

function fail(message) {
  console.error(message);
  process.exit(1);
}

function spkiOf(keyObject) {
  return createPublicKey(keyObject).export({format:'der', type:'spki'}).toString('base64');
}

function issueCodes(count) {
  const output = resolve(values.out);
  const requestedLedger = resolve(values.ledger);
  const ledgerPath = existsSync(requestedLedger)
    ? realpathSync(requestedLedger)
    : join(realpathSync(dirname(requestedLedger)), basename(requestedLedger));
  const lock = `${ledgerPath}.lock`;
  try {
    mkdirSync(lock, {mode:0o700});
  } catch (error) {
    if (error.code === 'EEXIST') throw new Error(`ledger locked at ${lock}. No reservation or CSV was created.`);
    throw error;
  }

  let outcome = 'No reservation was confirmed. CSV was not published';
  try {
    if (existsSync(output)) throw new Error(`${output} exists; refusing to overwrite issued codes`);
    const hasLedger = existsSync(ledgerPath);
    if (!hasLedger && !values.init) throw new Error(`${ledgerPath} is missing; pass --init only for a brand-new key`);
    if (hasLedger && statSync(ledgerPath).nlink > 1) throw new Error('the ledger must not have hard links');
    const ledger = hasLedger ? JSON.parse(readFileSync(ledgerPath, 'utf8')) : {keys:{}};
    const pem = readFileSync(values.key, 'utf8');
    const publicKey = spkiOf(createPrivateKey(pem));
    const entry = ledger.keys[keyId] ?? {publicKey, lastSerial:0};
    if (entry.publicKey !== publicKey) throw new Error('the key does not match this key id in the ledger');
    if (!Number.isSafeInteger(entry.lastSerial) || entry.lastSerial < 0) throw new Error('invalid lastSerial in the ledger');
    const first = entry.lastSerial + 1;
    const last = entry.lastSerial + count;
    const now = Date.now();
    const rows = ['serial,code'];
    for (let serial = first; serial <= last; serial++) {
      rows.push(`${serial},${signCode(pem, {keyId, serial, issuedAtMs:now})}`);
    }

    ledger.keys[keyId] = {...entry, lastSerial:last};
    const reservation = join(lock, 'reserved.json');
    writeFileSync(reservation, JSON.stringify(ledger, null, 2) + '\n', {mode:0o600, flag:'wx', flush:true});
    renameSync(reservation, ledgerPath);
    const ledgerDirectory = openSync(dirname(ledgerPath), 'r');
    try { fsyncSync(ledgerDirectory); }
    finally { closeSync(ledgerDirectory); }
    outcome = `Reserved serials ${first}-${last}. CSV was not published`;

    // Publish complete bytes atomically and keep the no-overwrite guarantee.
    const outputDirectory = realpathSync(dirname(output));
    if (outputDirectory === lock) throw new Error('the output directory is reserved for the ledger lock');
    const staging = mkdtempSync(join(outputDirectory, '.activation-csv-'));
    try {
      const csv = join(staging, 'codes.csv');
      writeFileSync(csv, rows.join('\n') + '\n', {mode:0o600, flag:'wx', flush:true});
      linkSync(csv, join(outputDirectory, basename(output)));
      outcome = `Reserved serials ${first}-${last}. CSV was published`;
    } finally {
      rmSync(staging, {recursive:true});
    }
    console.log(`issued serials ${first}-${last} for key ${keyId}`);
  } catch (error) {
    throw new Error(`${outcome}. ${error.message}`);
  } finally {
    try { rmSync(lock, {recursive:true}); }
    catch (error) {
      console.error(`${outcome}. Could not remove ledger lock at ${lock}. ${error.message}`);
      process.exitCode = 1;
    }
  }
}

if (command === 'keygen') {
  if (!values.out) fail('--out is required');
  if (existsSync(values.out)) fail(`${values.out} exists; refusing to overwrite a key`);
  const {privateKey} = generateKeyPairSync('ec', {namedCurve:'prime256v1'});
  writeFileSync(values.out, privateKey.export({format:'pem', type:'pkcs8'}), {mode:0o600, flag:'wx'});
  console.log(`key id ${keyId}\npublic key (SPKI, base64) for the app:\n${spkiOf(privateKey)}`);
} else if (command === 'issue') {
  const count = Number(values.count);
  if (!values.key || !values.ledger || !values.out || !Number.isInteger(count) || count < 1 || count > 10000) {
    fail('issue needs --key, --key-id, --ledger, --out and --count between 1 and 10000');
  }
  try { issueCodes(count); }
  catch (error) { fail(error.message); }
} else if (command === 'verify') {
  if (!values.public || positionals.length !== 1) fail('verify needs --key-id, --public and one code');
  console.log(JSON.stringify(verifyCode(positionals[0], {[keyId]:values.public})));
} else if (command === 'pool-sql') {
  // For `wrangler d1 execute vesqen-usage --remote --file <pool.sql>`. Existing serials are left
  // alone, so uploading the same file twice changes nothing.
  if (!values.codes || !values.out || !Number.isInteger(keyId)) fail('pool-sql needs --key-id, --codes and --out');
  if (existsSync(values.out)) fail(`${values.out} exists; refusing to overwrite`);
  const rows = readFileSync(values.codes, 'utf8').trim().split('\n').slice(1).map(row => row.split(','));
  const lines = rows.map(([serial, code]) => {
    if (!/^\d+$/.test(serial) || !/^[0-9A-HJKMNP-TV-Z]{117}$/.test(code)) fail(`bad row for serial ${serial}`);
    const issued = readPayload(decode(code));
    if (issued.keyId !== keyId || issued.serial !== Number(serial)) {
      fail(`pool identity mismatch for key ${keyId}, serial ${serial}: code contains ${issued.keyId}:${issued.serial}`);
    }
    return `INSERT OR IGNORE INTO activation_codes(key_id, serial, code) VALUES(${keyId}, ${Number(serial)}, '${code}');`;
  });
  writeFileSync(values.out, lines.join('\n') + '\n', {mode:0o600, flag:'wx'});
  console.log(`${lines.length} codes for key ${keyId} in ${values.out}`);
} else {
  fail('usage: activation-codes.js keygen|issue|verify|pool-sql (see the header of this file)');
}
