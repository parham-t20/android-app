require('dotenv').config();
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const express = require('express');
const { TelegramClient } = require('telegram');
const { StringSession } = require('telegram/sessions');
const { NewMessage } = require('telegram/events');

const PORT = Number(process.env.PORT || 8443);
const AUTH_TOKEN = process.env.TELEFLOW_RELAY_TOKEN || '';
const VAULT_FILE = path.join(__dirname, 'data', 'vault.json');

if (!AUTH_TOKEN || AUTH_TOKEN.length < 8) {
  console.error('TELEFLOW_RELAY_TOKEN (min 8 characters) must be configured in environment.');
  process.exit(1);
}

fs.mkdirSync(path.dirname(VAULT_FILE), { recursive: true });

const app = express();
app.use(express.json({ limit: '1mb' }));

function requireBearerAuth(req, res, next) {
  const header = req.headers.authorization || '';
  const token = header.startsWith('Bearer ') ? header.slice(7).trim() : '';
  if (!token || !crypto.timingSafeEqual(Buffer.from(token), Buffer.from(AUTH_TOKEN))) {
    return res.status(401).json({ ok: false, error: 'Unauthorized' });
  }
  return next();
}

function decryptVaultEnvelope(envelope, secretToken) {
  const salt = Buffer.from(envelope.saltBase64, 'base64');
  const iv = Buffer.from(envelope.ivBase64, 'base64');
  const combined = Buffer.from(envelope.ciphertextBase64, 'base64');
  const tag = combined.subarray(combined.length - 16);
  const ciphertext = combined.subarray(0, combined.length - 16);

  const key = crypto.pbkdf2Sync(secretToken, salt, 100000, 32, 'sha256');
  const decipher = crypto.createDecipheriv('aes-256-gcm', key, iv);
  decipher.setAuthTag(tag);
  const decrypted = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
  return JSON.parse(decrypted.toString('utf8'));
}

let activeTasks = [];
let accountClients = new Map();
let executionLog = [];

async function ensureWorkerClients(accounts) {
  for (const acc of accounts) {
    if (accountClients.has(acc.slotId)) continue;
    const sessionEnvKey = `TELEGRAM_STRING_SESSION_SLOT_${acc.slotId}`;
    const savedSession = process.env[sessionEnvKey] || '';
    if (!savedSession) {
      // Without a provisioned server MTProto session string, keep schedule queued safely
      continue;
    }
    const client = new TelegramClient(
      new StringSession(savedSession),
      Number(acc.apiId),
      String(acc.apiHash),
      { connectionRetries: 5 }
    );
    await client.connect();
    accountClients.set(acc.slotId, client);

    client.addEventHandler(async (event) => {
      const msg = event.message;
      if (!msg || !msg.replyMarkup || !msg.replyMarkup.rows) return;
      for (const task of activeTasks) {
        if (!task.isEnabled || task.taskCategory !== 'INLINE_KEYBOARD') continue;
        if (task.accountSlot !== acc.slotId) continue;
        if (!task.targetPeerIds.includes(Number(msg.chatId))) continue;
        for (const row of msg.replyMarkup.rows) {
          for (const btn of row.buttons || []) {
            if (!btn || !btn.text || !btn.data) continue;
            const text = String(btn.text).trim();
            const kw = String(task.inlineKeyword || '').trim();
            if (!kw) continue;
            const matched =
              task.inlineMatchMode === 'EXACT'
                ? text.toLowerCase() === kw.toLowerCase()
                : task.inlineMatchMode === 'STARTS_WITH'
                  ? text.toLowerCase().startsWith(kw.toLowerCase())
                  : text.toLowerCase().includes(kw.toLowerCase());
            if (matched) {
              try {
                await msg.click({ data: btn.data });
                executionLog.unshift({
                  taskId: task.id,
                  status: 'ACTION_COMPLETED',
                  at: Date.now()
                });
              } catch (err) {
                executionLog.unshift({
                  taskId: task.id,
                  status: 'ACTION_FAILED',
                  error: err.message,
                  at: Date.now()
                });
              }
            }
          }
        }
      }
    }, new NewMessage({}));
  }
}

app.get('/api/v1/health', requireBearerAuth, (req, res) => {
  res.json({
    ok: true,
    service: 'teleflow-cloud-worker',
    activeWorkers: accountClients.size,
    serverTimeMs: Date.now()
  });
});

app.post('/api/v1/sync', requireBearerAuth, async (req, res) => {
  try {
    const vault = decryptVaultEnvelope(req.body, AUTH_TOKEN);
    activeTasks = Array.isArray(vault.tasks) ? vault.tasks : [];
    fs.writeFileSync(VAULT_FILE, JSON.stringify({ syncedAtMs: vault.syncedAtMs, tasks: activeTasks }, null, 2));
    await ensureWorkerClients(vault.accounts || []);
    res.json({
      ok: true,
      queuedTasks: activeTasks.length,
      serverTimeMs: Date.now(),
      message: `Synced ${activeTasks.length} encrypted task(s) to cloud worker`
    });
  } catch (err) {
    res.status(400).json({ ok: false, error: err.message || 'Invalid encrypted payload' });
  }
});

app.get('/api/v1/status', requireBearerAuth, (req, res) => {
  res.json({
    ok: true,
    queuedTasks: activeTasks.length,
    activeWorkers: accountClients.size,
    recentExecutions: executionLog.slice(0, 25)
  });
});

setInterval(async () => {
  const now = Date.now();
  for (const task of activeTasks) {
    if (!task.isEnabled || task.taskCategory !== 'SCHEDULED_MESSAGE') continue;
    if (!task.nextRunAtMs || now < task.nextRunAtMs) continue;
    const client = accountClients.get(task.accountSlot);
    if (!client) continue;

    // Advance nextRunAtMs immediately to prevent duplicate dispatch
    if (task.scheduleType === 'ONE_TIME') {
      task.isEnabled = false;
    } else if (task.scheduleType === 'CUSTOM_INTERVAL') {
      task.nextRunAtMs = now + Math.max(task.intervalSeconds || 60, 15) * 1000;
    } else {
      task.nextRunAtMs = now + 24 * 3600 * 1000;
    }

    for (const peerId of task.targetPeerIds || []) {
      try {
        await client.sendMessage(peerId, { message: task.messageText });
        executionLog.unshift({ taskId: task.id, peerId, status: 'EXECUTED', at: Date.now() });
      } catch (err) {
        executionLog.unshift({ taskId: task.id, peerId, status: 'FAILED', error: err.message, at: Date.now() });
      }
    }
  }
}, 1000);

app.listen(PORT, () => {
  console.log(`TELEFLOW Cloud Relay Worker listening on port ${PORT}`);
});
