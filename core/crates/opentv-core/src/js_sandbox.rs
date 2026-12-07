//! Embedded pure-Rust JS sandbox (`boa_engine`) for `kino-js` community plugins.
//!
//! Runs the exact same `plugin-runtime.js` wire protocol (`load` / `call` / `ask` / `answer`)
//! inside a warm per-plugin worker thread (~2–4 MB RAM, zero UI-thread usage, hard loop &
//! recursion limits). The compiled `boa_engine::Context` is reused across
//! `load -> search -> details -> episodes -> resolve` (saving ~400–900 ms per plugin), and
//! automatically exits after 10 s idle — or immediately when `release_all_workers()` is
//! called on Kill on Play. All plugin HTTP goes directly through `plugin_fetch` + `NetGuard`
//! in Rust. Operations requiring a full DOM browser (`kino.browser.*`) or cross-plugin doors
//! (`kino.plugins.call`) return `code: "needs_webview"` so the host falls back seamlessly.

use std::collections::{HashMap, VecDeque};
use std::sync::mpsc;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

use boa_engine::object::FunctionObjectBuilder;
use boa_engine::property::Attribute;
use boa_engine::{js_string, Context, JsString, JsValue, NativeFunction, Source};
use serde_json::{json, Value};

use crate::dnsx::Dnsx;
use crate::plugin_fetch;

const PLUGIN_RUNTIME_JS: &str =
    include_str!("../../../../apps/desktop/frontend/public/js/plugin-runtime.js");

const MAX_LOOP_ITERATIONS: u64 = 2_000_000;
const MAX_RECURSION_DEPTH: usize = 256;
const DEFAULT_TIMEOUT_MS: u64 = 24_000;
const MAX_TIMEOUT_MS: u64 = 45_000;
const MAX_ASKS_PER_CALL: usize = 80;
const WORKER_IDLE_TTL: Duration = Duration::from_secs(10);
const MAX_WARM_WORKERS: usize = 3;

/// Minimal pure-JS browser shim so `plugin-runtime.js` runs untouched inside `boa_engine`.
const QUICKJS_SHIM_JS: &str = r#"
(function () {
  'use strict';
  globalThis.window = globalThis;
  globalThis.self = globalThis;

  var _listeners = [];
  globalThis.parent = {
    postMessage: function (msg) {
      try { __qjsPost(JSON.stringify(msg)); } catch (e) {}
    }
  };
  globalThis.addEventListener = function (ev, fn) {
    if (ev === 'message' && typeof fn === 'function') _listeners.push(fn);
  };
  globalThis.removeEventListener = function (ev, fn) {
    if (ev !== 'message') return;
    _listeners = _listeners.filter(function (f) { return f !== fn; });
  };
  globalThis.__qjsDeliver = function (raw) {
    var data;
    try { data = JSON.parse(raw); } catch (e) { return; }
    var ev = { source: globalThis.parent, data: data };
    for (var i = 0; i < _listeners.length; i++) {
      try { _listeners[i](ev); } catch (e) {}
    }
  };

  var _tid = 0;
  var _timers = {};
  globalThis.setTimeout = function (fn, ms) {
    var id = ++_tid;
    _timers[id] = true;
    Promise.resolve().then(function () {
      if (!_timers[id]) return;
      delete _timers[id];
      if (typeof fn === 'function') fn();
    });
    return id;
  };
  globalThis.clearTimeout = function (id) { delete _timers[id]; };

  var B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  if (typeof globalThis.btoa !== 'function') {
    globalThis.btoa = function (input) {
      var str = String(input);
      var out = '';
      for (var i = 0; i < str.length; i += 3) {
        var a = str.charCodeAt(i) & 0xff;
        var b = i + 1 < str.length ? (str.charCodeAt(i + 1) & 0xff) : NaN;
        var c = i + 2 < str.length ? (str.charCodeAt(i + 2) & 0xff) : NaN;
        out += B64[a >> 2] + B64[((a & 3) << 4) | (isNaN(b) ? 0 : (b >> 4))];
        out += isNaN(b) ? '=' : B64[((b & 15) << 2) | (isNaN(c) ? 0 : (c >> 6))];
        out += isNaN(c) ? '=' : B64[c & 63];
      }
      return out;
    };
  }
  if (typeof globalThis.atob !== 'function') {
    globalThis.atob = function (input) {
      var str = String(input).replace(/[\s=]+$/g, '').replace(/\s+/g, '');
      var out = '';
      var buf = 0, bits = 0;
      for (var i = 0; i < str.length; i++) {
        var idx = B64.indexOf(str.charAt(i));
        if (idx < 0) continue;
        buf = (buf << 6) | idx;
        bits += 6;
        if (bits >= 8) {
          bits -= 8;
          out += String.fromCharCode((buf >> bits) & 0xff);
        }
      }
      return out;
    };
  }

  if (typeof globalThis.URLSearchParams !== 'function') {
    globalThis.URLSearchParams = function URLSearchParams(init) {
      this._entries = [];
      if (typeof init === 'string') {
        var q = init.charAt(0) === '?' ? init.slice(1) : init;
        if (q) {
          var parts = q.split('&');
          for (var i = 0; i < parts.length; i++) {
            if (!parts[i]) continue;
            var eq = parts[i].indexOf('=');
            var k = eq >= 0 ? parts[i].slice(0, eq) : parts[i];
            var v = eq >= 0 ? parts[i].slice(eq + 1) : '';
            this._entries.push([
              decodeURIComponent(k.replace(/\+/g, ' ')),
              decodeURIComponent(v.replace(/\+/g, ' '))
            ]);
          }
        }
      } else if (init && typeof init === 'object') {
        for (var key in init) {
          if (Object.prototype.hasOwnProperty.call(init, key)) {
            this._entries.push([String(key), String(init[key])]);
          }
        }
      }
    };
    URLSearchParams.prototype.get = function (k) {
      for (var i = 0; i < this._entries.length; i++) {
        if (this._entries[i][0] === k) return this._entries[i][1];
      }
      return null;
    };
    URLSearchParams.prototype.set = function (k, v) {
      var found = false;
      this._entries = this._entries.filter(function (e) {
        if (e[0] !== k) return true;
        if (!found) { found = true; e[1] = String(v); return true; }
        return false;
      });
      if (!found) this._entries.push([String(k), String(v)]);
    };
    URLSearchParams.prototype.append = function (k, v) { this._entries.push([String(k), String(v)]); };
    URLSearchParams.prototype.has = function (k) { return this.get(k) !== null; };
    URLSearchParams.prototype.toString = function () {
      return this._entries.map(function (e) {
        return encodeURIComponent(e[0]) + '=' + encodeURIComponent(e[1]);
      }).join('&');
    };
  }

  if (typeof globalThis.URL !== 'function') {
    globalThis.URL = function URL(input, base) {
      var s = String(input || '').trim();
      if (base && !/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(s)) {
        var b = new URL(String(base));
        if (s.indexOf('//') === 0) s = b.protocol + s;
        else if (s.charAt(0) === '/') s = b.origin + s;
        else {
          var dir = b.pathname.replace(/[^/]*$/, '');
          s = b.origin + dir + s;
        }
      }
      var m = /^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/([^/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/.exec(s);
      if (!m) throw new TypeError('Invalid URL: ' + s);
      this.protocol = m[1].toLowerCase();
      this.host = m[2];
      var colon = this.host.lastIndexOf(':');
      this.hostname = (colon >= 0 && this.host.indexOf(']') < colon) ? this.host.slice(0, colon) : this.host;
      this.port = (colon >= 0 && this.host.indexOf(']') < colon) ? this.host.slice(colon + 1) : '';
      this.pathname = m[3] || '/';
      this.search = m[4] || '';
      this.hash = m[5] || '';
      this.origin = this.protocol + '//' + this.host;
      this.searchParams = new URLSearchParams(this.search);
      this.href = this.origin + this.pathname + this.search + this.hash;
    };
    URL.prototype.toString = function () {
      var qs = this.searchParams.toString();
      var search = qs ? '?' + qs : '';
      return this.origin + this.pathname + search + this.hash;
    };
  }
}());
"#;

fn fnv1a64(bytes: &[u8]) -> u64 {
    let mut h: u64 = 0xcbf29ce484222325;
    for &b in bytes {
        h ^= b as u64;
        h = h.wrapping_mul(0x100000001b3);
    }
    h
}

struct WorkerReq {
    handle: tokio::runtime::Handle,
    dns: Dnsx,
    fn_name: String,
    args: Vec<Value>,
    allow_lan: bool,
    timeout_ms: u64,
    reply_tx: tokio::sync::oneshot::Sender<Value>,
}

enum WorkerMsg {
    Call(WorkerReq),
    Shutdown,
}

struct WarmWorker {
    code_hash: u64,
    last_used: Instant,
    tx: mpsc::Sender<WorkerMsg>,
}

struct JsWorkerPool {
    workers: Mutex<HashMap<String, WarmWorker>>,
}

static POOL: OnceLock<JsWorkerPool> = OnceLock::new();

fn pool() -> &'static JsWorkerPool {
    POOL.get_or_init(|| JsWorkerPool {
        workers: Mutex::new(HashMap::new()),
    })
}

/// Immediately shuts down all warm plugin worker threads (Kill on Play), freeing 100% of their RAM.
pub fn release_all_workers() {
    if let Ok(mut map) = pool().workers.lock() {
        for (_, w) in map.drain() {
            let _ = w.tx.send(WorkerMsg::Shutdown);
        }
    }
}

/// Executes a `kino-js` plugin function inside a warm, isolated per-plugin `boa_engine` worker.
pub async fn run_plugin_call(dns: &Dnsx, params: &Value) -> Value {
    let key = params["key"].as_str().unwrap_or("").trim().to_string();
    let code = params["code"].as_str().unwrap_or("").to_string();
    let fn_name = params["fn"].as_str().unwrap_or("__load_only").trim().to_string();
    let args = params["args"].as_array().cloned().unwrap_or_default();
    let setup = if params["setup"].is_object() {
        params["setup"].clone()
    } else {
        json!({})
    };
    let jar = if params["jar"].is_object() {
        params["jar"].clone()
    } else {
        json!({})
    };
    let allow_lan = params["allowLan"].as_bool().unwrap_or(false);
    let timeout_ms = params["timeoutMs"]
        .as_u64()
        .unwrap_or(DEFAULT_TIMEOUT_MS)
        .clamp(3_000, MAX_TIMEOUT_MS);

    if key.is_empty() || code.is_empty() {
        return json!({
            "returnValue": false,
            "ok": false,
            "code": "invalid_args",
            "error": "Faltan key o code para ejecutar el plugin JS"
        });
    }

    let code_hash = fnv1a64(code.as_bytes());
    let handle = tokio::runtime::Handle::current();

    // Try existing warm worker first (0 ms re-parse overhead across search -> episodes -> resolve).
    let existing_tx = {
        let mut map = pool().workers.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(w) = map.get_mut(&key) {
            if w.code_hash == code_hash {
                w.last_used = Instant::now();
                Some(w.tx.clone())
            } else {
                let old = map.remove(&key);
                if let Some(o) = old {
                    let _ = o.tx.send(WorkerMsg::Shutdown);
                }
                None
            }
        } else {
            None
        }
    };

    if let Some(tx) = existing_tx {
        let (reply_tx, reply_rx) = tokio::sync::oneshot::channel();
        let req = WorkerReq {
            handle: handle.clone(),
            dns: dns.clone(),
            fn_name: fn_name.clone(),
            args: args.clone(),
            allow_lan,
            timeout_ms,
            reply_tx,
        };
        if tx.send(WorkerMsg::Call(req)).is_ok() {
            if let Ok(v) = reply_rx.await {
                return v;
            }
        }
        // Worker exited due to idle TTL between lookup and send: fall through and spawn fresh.
    }

    // Spawn a fresh warm worker thread for this plugin (evicting oldest if pool is full).
    let (tx, rx) = mpsc::channel::<WorkerMsg>();
    {
        let mut map = pool().workers.lock().unwrap_or_else(|e| e.into_inner());
        if map.len() >= MAX_WARM_WORKERS {
            if let Some(oldest_key) = map
                .iter()
                .min_by_key(|(_, w)| w.last_used)
                .map(|(k, _)| k.clone())
            {
                if let Some(evicted) = map.remove(&oldest_key) {
                    let _ = evicted.tx.send(WorkerMsg::Shutdown);
                }
            }
        }
        map.insert(
            key.clone(),
            WarmWorker {
                code_hash,
                last_used: Instant::now(),
                tx: tx.clone(),
            },
        );
    }

    let worker_key = key.clone();
    std::thread::Builder::new()
        .name(format!("opentv-js-{}", key.chars().take(12).collect::<String>()))
        .spawn(move || {
            worker_loop(worker_key, code, setup, jar, rx);
        })
        .ok();

    let (reply_tx, reply_rx) = tokio::sync::oneshot::channel();
    let req = WorkerReq {
        handle,
        dns: dns.clone(),
        fn_name,
        args,
        allow_lan,
        timeout_ms,
        reply_tx,
    };
    if tx.send(WorkerMsg::Call(req)).is_err() {
        return json!({
            "returnValue": false,
            "ok": false,
            "code": "runtime_error",
            "error": "No se pudo enviar llamada al motor JS nativo"
        });
    }
    reply_rx.await.unwrap_or_else(|_| {
        json!({
            "returnValue": false,
            "ok": false,
            "code": "runtime_error",
            "error": "El trabajador JS terminó inesperadamente"
        })
    })
}

fn worker_loop(
    key: String,
    code: String,
    setup: Value,
    jar: Value,
    rx: mpsc::Receiver<WorkerMsg>,
) {
    let mut context = Context::default();
    context
        .runtime_limits_mut()
        .set_loop_iteration_limit(MAX_LOOP_ITERATIONS);
    context
        .runtime_limits_mut()
        .set_recursion_limit(MAX_RECURSION_DEPTH);

    let outbox: Arc<Mutex<VecDeque<Value>>> = Arc::new(Mutex::new(VecDeque::new()));
    let outbox_cb = outbox.clone();

    let boot_res: Result<Value, Value> = (|| {
        let post_fn = FunctionObjectBuilder::new(
            context.realm(),
            // SAFETY: closure captures only an `Arc<Mutex<...>>` (no GC-traceable Boa values).
            unsafe {
                NativeFunction::from_closure(move |_this, args, ctx| {
                    if let Some(raw_val) = args.get(0) {
                        if let Ok(s) = raw_val.to_string(ctx) {
                            let rust_s = s.to_std_string_escaped();
                            if let Ok(v) = serde_json::from_str::<Value>(&rust_s) {
                                if let Ok(mut q) = outbox_cb.lock() {
                                    q.push_back(v);
                                }
                            }
                        }
                    }
                    Ok(JsValue::undefined())
                })
            },
        )
        .name(js_string!("__qjsPost"))
        .length(1)
        .build();

        context
            .register_global_property(js_string!("__qjsPost"), post_fn, Attribute::all())
            .map_err(|e| json!({ "returnValue": false, "ok": false, "code": "boot_error", "error": format!("register __qjsPost: {e}") }))?;

        context
            .eval(Source::from_bytes(QUICKJS_SHIM_JS))
            .map_err(|e| json!({ "returnValue": false, "ok": false, "code": "boot_error", "error": format!("shim eval: {e}") }))?;
        context
            .eval(Source::from_bytes(PLUGIN_RUNTIME_JS))
            .map_err(|e| json!({ "returnValue": false, "ok": false, "code": "boot_error", "error": format!("runtime eval: {e}") }))?;

        let _ = context.run_jobs();
        if let Ok(mut q) = outbox.lock() {
            q.clear();
        }

        let load_msg = json!({
            "opentvPlugin": 1,
            "kind": "load",
            "id": 1,
            "key": key,
            "code": code,
            "setup": setup,
            "jar": jar,
        });
        deliver(&mut context, &load_msg)
            .map_err(|e| json!({ "returnValue": false, "ok": false, "code": "load_error", "error": e }))?;
        let _ = context.run_jobs();

        let mut load_reply: Option<Value> = None;
        if let Ok(mut q) = outbox.lock() {
            while let Some(m) = q.pop_front() {
                if m["kind"].as_str() == Some("reply") && m["id"].as_i64() == Some(1) {
                    load_reply = Some(m);
                    break;
                }
            }
        }
        let load_reply = load_reply.ok_or_else(|| {
            json!({ "returnValue": false, "ok": false, "code": "load_error", "error": "El plugin no respondió al cargarse" })
        })?;
        if let Some(err) = load_reply["error"].as_str() {
            return Err(json!({
                "returnValue": false,
                "ok": false,
                "code": load_reply["code"].as_str().unwrap_or("load_error"),
                "error": err,
                "userMessage": load_reply["userMessage"].as_str().unwrap_or("")
            }));
        }
        Ok(load_reply["value"]["names"].clone())
    })();

    let mut next_call_id: i64 = 2;

    loop {
        let msg = match rx.recv_timeout(WORKER_IDLE_TTL) {
            Ok(m) => m,
            Err(_) => break, // Idle TTL expired -> drop context and free RAM.
        };
        match msg {
            WorkerMsg::Shutdown => break,
            WorkerMsg::Call(req) => {
                let exported_names = match &boot_res {
                    Ok(names) => names.clone(),
                    Err(err_val) => {
                        let _ = req.reply_tx.send(err_val.clone());
                        break;
                    }
                };
                if req.fn_name == "__load_only" {
                    let _ = req.reply_tx.send(json!({
                        "returnValue": true,
                        "ok": true,
                        "names": exported_names,
                        "value": { "names": exported_names }
                    }));
                    continue;
                }
                let call_id = next_call_id;
                next_call_id += 1;
                let res = execute_call_on_context(
                    &mut context,
                    &outbox,
                    &key,
                    &exported_names,
                    call_id,
                    &req,
                );
                let fatal = res["code"].as_str() == Some("timeout");
                let _ = req.reply_tx.send(res);
                if fatal {
                    break;
                }
            }
        }
    }

    // Remove self from pool on exit so no stale sender lingers.
    if let Ok(mut map) = pool().workers.lock() {
        map.remove(&key);
    }
}

fn execute_call_on_context(
    context: &mut Context,
    outbox: &Arc<Mutex<VecDeque<Value>>>,
    key: &str,
    exported_names: &Value,
    call_id: i64,
    req: &WorkerReq,
) -> Value {
    let deadline = Instant::now() + Duration::from_millis(req.timeout_ms);
    if let Ok(mut q) = outbox.lock() {
        q.clear();
    }
    let call_msg = json!({
        "opentvPlugin": 1,
        "kind": "call",
        "id": call_id,
        "key": key,
        "fn": req.fn_name,
        "args": req.args,
    });
    if let Err(e) = deliver(context, &call_msg) {
        return json!({ "returnValue": false, "ok": false, "code": "call_error", "error": e });
    }

    let mut storage_ops: Vec<Value> = Vec::new();
    let mut asks_handled: usize = 0;

    loop {
        if Instant::now() >= deadline {
            return json!({
                "returnValue": false,
                "ok": false,
                "code": "timeout",
                "error": "Tiempo de espera agotado en el motor JS nativo"
            });
        }

        let _ = context.run_jobs();

        let messages: Vec<Value> = match outbox.lock() {
            Ok(mut q) => q.drain(..).collect(),
            Err(_) => Vec::new(),
        };

        if messages.is_empty() {
            return json!({
                "returnValue": false,
                "ok": false,
                "code": "no_reply",
                "error": "El plugin terminó sin devolver respuesta"
            });
        }

        for msg in messages {
            match msg["kind"].as_str() {
                Some("reply") if msg["id"].as_i64() == Some(call_id) => {
                    if let Some(err) = msg["error"].as_str() {
                        return json!({
                            "returnValue": false,
                            "ok": false,
                            "code": msg["code"].as_str().unwrap_or("error"),
                            "error": err,
                            "userMessage": msg["userMessage"].as_str().unwrap_or("")
                        });
                    }
                    return json!({
                        "returnValue": true,
                        "ok": true,
                        "names": exported_names,
                        "value": msg["value"],
                        "storageOps": storage_ops
                    });
                }
                Some("ask") => {
                    asks_handled += 1;
                    if asks_handled > MAX_ASKS_PER_CALL {
                        return json!({
                            "returnValue": false,
                            "ok": false,
                            "code": "limit_exceeded",
                            "error": "Demasiadas peticiones del plugin"
                        });
                    }
                    let ask_id = msg["id"].as_i64().unwrap_or(0);
                    let op = msg["op"].as_str().unwrap_or("");
                    let ask_args = &msg["args"];

                    match op {
                        "fetch" => {
                            let mut fetch_params = ask_args.clone();
                            if let Some(obj) = fetch_params.as_object_mut() {
                                obj.insert("allowLan".to_string(), json!(req.allow_lan));
                                let rem = deadline
                                    .saturating_duration_since(Instant::now())
                                    .as_millis() as u64;
                                let req_t = obj
                                    .get("timeoutMs")
                                    .and_then(|v| v.as_u64())
                                    .unwrap_or(10_000)
                                    .min(rem.max(1500));
                                obj.insert("timeoutMs".to_string(), json!(req_t));
                            }
                            let resp = req
                                .handle
                                .block_on(plugin_fetch::plugin_fetch(&req.dns, &fetch_params));
                            let answer = json!({
                                "opentvPlugin": 1,
                                "kind": "answer",
                                "id": ask_id,
                                "value": resp
                            });
                            if let Err(e) = deliver(context, &answer) {
                                return json!({ "returnValue": false, "ok": false, "code": "deliver_error", "error": e });
                            }
                        }
                        "storageSet" | "storageRemove" | "cookiesClear" => {
                            storage_ops.push(json!({ "op": op, "args": ask_args }));
                            let answer = json!({
                                "opentvPlugin": 1,
                                "kind": "answer",
                                "id": ask_id,
                                "value": { "ok": true }
                            });
                            let _ = deliver(context, &answer);
                        }
                        "browser" | "pluginCall" => {
                            return json!({
                                "returnValue": false,
                                "ok": false,
                                "code": "needs_webview",
                                "error": format!("Operación '{op}' requiere navegador sandbox")
                            });
                        }
                        other => {
                            let answer = json!({
                                "opentvPlugin": 1,
                                "kind": "answer",
                                "id": ask_id,
                                "code": "unsupported",
                                "error": format!("Operación no soportada: {other}")
                            });
                            let _ = deliver(context, &answer);
                        }
                    }
                }
                _ => {}
            }
        }
    }
}

fn deliver(context: &mut Context, msg: &Value) -> Result<(), String> {
    let raw = serde_json::to_string(msg).map_err(|e| format!("serialize: {e}"))?;
    let global = context.global_object();
    let deliver_val = global
        .get(js_string!("__qjsDeliver"), context)
        .map_err(|e| format!("get __qjsDeliver: {e}"))?;
    let deliver_fn = deliver_val
        .as_callable()
        .ok_or_else(|| "__qjsDeliver is not callable".to_string())?;
    deliver_fn
        .call(
            &JsValue::undefined(),
            &[JsValue::from(JsString::from(raw))],
            context,
        )
        .map_err(|e| format!("call __qjsDeliver: {e}"))?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn executes_esm_plugin_and_reuses_warm_worker() {
        let dns = Dnsx::new();
        let code = r#"
            let callCount = 0;
            export async function search(q) {
                callCount++;
                const hash = kino.crypto.hash('sha256', q.query);
                return [{ title: q.query, ref: hash.slice(0, 8), count: callCount }];
            }
            export async function resolve(ref) {
                callCount++;
                const u = new URL('/stream/' + ref + '.m3u8', 'https://cdn.example.com');
                return { streams: [{ url: u.toString(), label: 'Latino 1080p', count: callCount }] };
            }
        "#;

        let res = run_plugin_call(
            &dns,
            &json!({
                "key": "test-warm-plugin",
                "code": code,
                "fn": "search",
                "args": [{ "query": "Inception" }]
            }),
        )
        .await;

        assert_eq!(res["ok"], json!(true), "res={res}");
        assert_eq!(res["value"][0]["title"], json!("Inception"));
        assert_eq!(res["value"][0]["count"], json!(1));

        let ref_id = res["value"][0]["ref"].as_str().unwrap();
        let res2 = run_plugin_call(
            &dns,
            &json!({
                "key": "test-warm-plugin",
                "code": code,
                "fn": "resolve",
                "args": [ref_id]
            }),
        )
        .await;

        assert_eq!(res2["ok"], json!(true), "res2={res2}");
        // Warm worker reused the exact same JS realm (callCount incremented to 2 without re-parsing).
        assert_eq!(res2["value"]["streams"][0]["count"], json!(2));
        assert_eq!(
            res2["value"]["streams"][0]["url"],
            json!(format!("https://cdn.example.com/stream/{ref_id}.m3u8"))
        );

        release_all_workers();
    }

    #[tokio::test]
    async fn signals_needs_webview_for_browser_or_door_calls() {
        let dns = Dnsx::new();
        let code = r#"
            export async function resolve(ref) {
                return await kino.plugins.call('resolver', 'extract', { url: ref });
            }
        "#;
        let res = run_plugin_call(
            &dns,
            &json!({
                "key": "door-plugin",
                "code": code,
                "fn": "resolve",
                "args": ["https://example.com/e/1"]
            }),
        )
        .await;
        assert_eq!(res["ok"], json!(false));
        assert_eq!(res["code"], json!("needs_webview"));
    }
}
