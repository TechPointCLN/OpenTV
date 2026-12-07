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

const MAX_LOOP_ITERATIONS: u64 = 10_000_000;
const MAX_RECURSION_DEPTH: usize = 512;
const DEFAULT_TIMEOUT_MS: u64 = 24_000;
const MAX_TIMEOUT_MS: u64 = 45_000;
const MAX_ASKS_PER_CALL: usize = 80;
const WORKER_IDLE_TTL: Duration = Duration::from_secs(10);
const MAX_WARM_WORKERS: usize = 5;
const DOOR_CACHE_TTL: Duration = Duration::from_secs(30 * 60);
const APPROVED_HELPER_REPOS: &[&str] = &["xuper-plugin/kino-plugin-kino-resolver"];

static DOOR_CODE_CACHE: OnceLock<Mutex<HashMap<String, (Instant, String, Value)>>> = OnceLock::new();

fn door_cache() -> &'static Mutex<HashMap<String, (Instant, String, Value)>> {
    DOOR_CODE_CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

fn is_valid_ident(s: &str) -> bool {
    !s.is_empty() && s.len() <= 32 && s.bytes().all(|b| b.is_ascii_alphanumeric())
}

async fn fetch_approved_door_source(
    dns: &Dnsx,
    manifest: &Value,
    door: &str,
) -> Result<(String, String, Value), (String, String)> {
    let want = manifest
        .get("consumes")
        .and_then(|c| c.get(door))
        .and_then(|v| v.as_object())
        .ok_or_else(|| ("provider_missing".to_string(), format!("Sin proveedor para {door}")))?;
    let raw_repo = want
        .get("repo")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .trim();
    let repo_lower = raw_repo.to_ascii_lowercase();
    if !APPROVED_HELPER_REPOS.contains(&repo_lower.as_str()) {
        return Err((
            "provider_missing".to_string(),
            format!("Plugin auxiliar no verificado: {raw_repo}"),
        ));
    }
    let commit = want
        .get("commit")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|c| c.len() >= 7 && c.len() <= 40 && c.bytes().all(|b| b.is_ascii_hexdigit()))
        .unwrap_or("HEAD");
    let base = format!("https://raw.githubusercontent.com/{raw_repo}/{commit}");

    // Check 30-minute in-memory cache first.
    if let Ok(map) = door_cache().lock() {
        if let Some((saved_at, code, helper_manifest)) = map.get(&base) {
            if saved_at.elapsed() < DOOR_CACHE_TTL {
                return Ok((format!("door:{repo_lower}"), code.clone(), helper_manifest.clone()));
            }
        }
    }

    let manifest_res = plugin_fetch::plugin_fetch(
        dns,
        &json!({ "url": format!("{base}/kino-plugin.json"), "method": "GET", "timeoutMs": 10_000, "allowLan": false }),
    )
    .await;
    let helper_manifest: Value = manifest_res["text"]
        .as_str()
        .and_then(|t| serde_json::from_str(t).ok())
        .unwrap_or_else(|| json!({}));

    let entry = helper_manifest["entry"]
        .as_str()
        .map(str::trim)
        .filter(|s| !s.is_empty() && !s.contains("..") && !s.starts_with('/'))
        .unwrap_or("plugin.js");
    let code_res = plugin_fetch::plugin_fetch(
        dns,
        &json!({ "url": format!("{base}/{entry}"), "method": "GET", "timeoutMs": 12_000, "allowLan": false }),
    )
    .await;
    let code = code_res["text"].as_str().unwrap_or("").to_string();
    if code.is_empty() {
        return Err((
            "provider_missing".to_string(),
            format!("No se pudo descargar el plugin auxiliar {raw_repo}"),
        ));
    }

    // Verify optional pinned SHA-256 if caller declared one.
    if let Some(expected_raw) = want
        .get("sha256")
        .or_else(|| want.get("hash"))
        .and_then(|v| v.as_str())
    {
        let expected = expected_raw
            .trim()
            .trim_start_matches("sha256:")
            .trim_start_matches("sha256-")
            .to_ascii_lowercase();
        if expected.len() == 64 && expected.bytes().all(|b| b.is_ascii_hexdigit()) {
            use sha2::{Digest, Sha256};
            let actual: String = Sha256::digest(code.as_bytes())
                .iter()
                .map(|b| format!("{b:02x}"))
                .collect();
            if actual != expected {
                return Err((
                    "provider_missing".to_string(),
                    format!("El plugin auxiliar {raw_repo} no coincide con el SHA-256 fijado"),
                ));
            }
        }
    }

    if let Ok(mut map) = door_cache().lock() {
        map.insert(base, (Instant::now(), code.clone(), helper_manifest.clone()));
    }
    Ok((format!("door:{repo_lower}"), code, helper_manifest))
}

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
    var delay = Math.min(3000, Math.max(0, Number(ms) || 0));
    Promise.resolve().then(function () {
      if (!_timers[id]) return;
      if (delay >= 15 && typeof __qjsSleep === 'function') {
        try { __qjsSleep(delay); } catch (e) {}
      }
      if (!_timers[id]) return;
      delete _timers[id];
      if (typeof fn === 'function') fn();
    });
    return id;
  };
  globalThis.clearTimeout = function (id) { delete _timers[id]; };

  if (typeof globalThis.console !== 'object' || !globalThis.console) {
    var _noop = function () {};
    globalThis.console = { log: _noop, warn: _noop, error: _noop, info: _noop, debug: _noop };
  }
  if (typeof globalThis.performance !== 'object' || !globalThis.performance) {
    var _t0 = Date.now();
    globalThis.performance = { now: function () { return Date.now() - _t0; } };
  }
  if (typeof globalThis.structuredClone !== 'function') {
    globalThis.structuredClone = function (v) { return v === undefined ? undefined : JSON.parse(JSON.stringify(v)); };
  }
  if (typeof globalThis.crypto !== 'object' || !globalThis.crypto) {
    globalThis.crypto = {
      getRandomValues: function (arr) {
        if (arr && typeof arr.length === 'number') {
          for (var i = 0; i < arr.length; i++) arr[i] = Math.floor(Math.random() * 256);
        }
        return arr;
      }
    };
  }
  if (typeof globalThis.TextEncoder !== 'function') {
    globalThis.TextEncoder = function TextEncoder() {};
    TextEncoder.prototype.encode = function (str) {
      var s = unescape(encodeURIComponent(String(str || '')));
      var out = new Uint8Array(s.length);
      for (var i = 0; i < s.length; i++) out[i] = s.charCodeAt(i) & 0xff;
      return out;
    };
  }
  if (typeof globalThis.TextDecoder !== 'function') {
    globalThis.TextDecoder = function TextDecoder() {};
    TextDecoder.prototype.decode = function (bytes) {
      if (!bytes) return '';
      var arr = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes.buffer || bytes);
      var s = '';
      for (var i = 0; i < arr.length; i++) s += String.fromCharCode(arr[i] & 0xff);
      try { return decodeURIComponent(escape(s)); } catch (e) { return s; }
    };
  }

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
  if (typeof globalThis.DOMParser !== 'function') {
    globalThis.DOMParser = function DOMParser() {};
    DOMParser.prototype.parseFromString = function (html) {
      var src = String(html || '');
      return {
        querySelectorAll: function (css) {
          try { return JSON.parse(__qjsHtmlSelect(src, String(css || ''))); } catch (e) { return []; }
        },
        querySelector: function (css) {
          var list = this.querySelectorAll(css);
          return list.length ? list[0] : null;
        }
      };
    };
  }
}());
"#;

/// Native Rust HTML5 + CSS3 selector backing `DOMParser` / `kino.html.select(html, css)`.
fn html_select_json(html: &str, css: &str) -> String {
    let Ok(selector) = scraper::Selector::parse(css) else {
        return "[]".to_string();
    };
    let doc = scraper::Html::parse_document(html);
    let mut out = Vec::new();
    for el in doc.select(&selector).take(500) {
        let attrs: Vec<Value> = el
            .value()
            .attrs()
            .map(|(k, v)| json!({ "name": k, "value": v }))
            .collect();
        let text: String = el.text().collect();
        out.push(json!({
            "tagName": el.value().name().to_ascii_uppercase(),
            "textContent": text,
            "innerHTML": el.inner_html(),
            "attributes": attrs
        }));
    }
    serde_json::to_string(&out).unwrap_or_else(|_| "[]".to_string())
}

fn cookie_host_from(url_or_domain: &str) -> String {
    let s = url_or_domain.trim().to_ascii_lowercase();
    let host = url::Url::parse(&s)
        .ok()
        .and_then(|u| u.host_str().map(|h| h.to_string()))
        .unwrap_or(s);
    host.trim_start_matches('.')
        .split(':')
        .next()
        .unwrap_or("")
        .to_string()
}

fn cookie_header_for(jar: &HashMap<String, HashMap<String, String>>, target_url: &str) -> String {
    let host = cookie_host_from(target_url);
    if host.is_empty() {
        return String::new();
    }
    let mut merged: HashMap<String, String> = HashMap::new();
    for (dom, map) in jar {
        if host == *dom || (host.len() > dom.len() && host.ends_with(&format!(".{dom}"))) {
            for (k, v) in map {
                merged.insert(k.clone(), v.clone());
            }
        }
    }
    merged
        .into_iter()
        .map(|(k, v)| format!("{k}={v}"))
        .collect::<Vec<_>>()
        .join("; ")
}

fn absorb_cookies(
    jar: &mut HashMap<String, HashMap<String, String>>,
    set_cookies: Option<&Value>,
    target_url: &str,
) {
    let Some(arr) = set_cookies.and_then(|v| v.as_array()) else {
        return;
    };
    let default_host = cookie_host_from(target_url);
    if default_host.is_empty() {
        return;
    }
    for item in arr {
        let Some(raw) = item.as_str() else { continue };
        let mut parts = raw.split(';');
        let Some(pair) = parts.next() else { continue };
        let Some((name, val)) = pair.split_once('=') else { continue };
        let name = name.trim();
        let val = val.trim();
        if name.is_empty() {
            continue;
        }
        let mut domain = default_host.clone();
        for attr in parts {
            let trimmed = attr.trim();
            if let Some((ak, av)) = trimmed.split_once('=') {
                if ak.trim().eq_ignore_ascii_case("domain") {
                    let d = av.trim().trim_start_matches('.').to_ascii_lowercase();
                    if !d.is_empty()
                        && (default_host == d || default_host.ends_with(&format!(".{d}")))
                    {
                        domain = d;
                    }
                }
            }
        }
        if jar.len() > 64 && !jar.contains_key(&domain) {
            continue;
        }
        let entry = jar.entry(domain).or_default();
        if entry.len() < 64 || entry.contains_key(name) {
            entry.insert(name.to_string(), val.to_string());
        }
    }
}

fn jar_from_value(v: &Value) -> HashMap<String, HashMap<String, String>> {
    let mut out = HashMap::new();
    let Some(obj) = v.as_object() else { return out };
    for (dom, inner) in obj {
        let Some(imap) = inner.as_object() else { continue };
        let mut cookies = HashMap::new();
        for (k, val) in imap {
            if let Some(s) = val.as_str() {
                cookies.insert(k.clone(), s.to_string());
            }
        }
        if !cookies.is_empty() {
            out.insert(dom.clone(), cookies);
        }
    }
    out
}

fn jar_to_value(jar: &HashMap<String, HashMap<String, String>>) -> Value {
    let mut root = serde_json::Map::new();
    for (dom, map) in jar {
        let mut inner = serde_json::Map::new();
        for (k, v) in map {
            inner.insert(k.clone(), Value::String(v.clone()));
        }
        root.insert(dom.clone(), Value::Object(inner));
    }
    Value::Object(root)
}

fn encode_form_component(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for &b in s.as_bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else if b == b' ' {
            out.push('+');
        } else {
            use std::fmt::Write;
            let _ = write!(&mut out, "%{b:02X}");
        }
    }
    out
}

/// Unwraps `plugin-runtime.js`'s `{ url, opts: { method, headers, body, bodyJson, bodyForm, ... } }`
/// into the flat parameter object expected by `plugin_fetch::plugin_fetch`.
fn build_plugin_fetch_params(
    ask_args: &Value,
    jar: &HashMap<String, HashMap<String, String>>,
    allow_lan: bool,
    remaining_ms: u64,
) -> Value {
    let url = ask_args["url"].as_str().unwrap_or("").trim().to_string();
    let opts = ask_args.get("opts").and_then(|v| v.as_object());

    let method = opts
        .and_then(|o| o.get("method"))
        .and_then(|v| v.as_str())
        .unwrap_or("GET")
        .to_ascii_uppercase();

    let mut headers = serde_json::Map::new();
    if let Some(hdrs) = opts.and_then(|o| o.get("headers")).and_then(|v| v.as_object()) {
        for (k, v) in hdrs {
            if let Some(s) = v.as_str() {
                headers.insert(k.clone(), Value::String(s.to_string()));
            }
        }
    }
    let has_cookie = headers.keys().any(|k| k.eq_ignore_ascii_case("cookie"));
    if !has_cookie {
        let cookie = cookie_header_for(jar, &url);
        if !cookie.is_empty() {
            headers.insert("Cookie".to_string(), Value::String(cookie));
        }
    }

    let timeout_ms = opts
        .and_then(|o| o.get("timeoutMs"))
        .and_then(|v| v.as_u64())
        .unwrap_or(12_000)
        .min(remaining_ms.max(1500));

    let mut params = serde_json::Map::new();
    params.insert("url".to_string(), Value::String(url));
    params.insert("method".to_string(), Value::String(method));
    params.insert("timeoutMs".to_string(), json!(timeout_ms));
    params.insert("allowLan".to_string(), json!(allow_lan));

    if let Some(o) = opts {
        if let Some(redir) = o.get("redirect").and_then(|v| v.as_str()) {
            params.insert("redirect".to_string(), Value::String(redir.to_string()));
        }
        if let Some(max_b) = o.get("maxBytes").and_then(|v| v.as_u64()) {
            if max_b > 0 {
                params.insert("maxBytes".to_string(), json!(max_b));
            }
        }
        if let Some(body) = o.get("body").and_then(|v| v.as_str()) {
            params.insert("body".to_string(), Value::String(body.to_string()));
        }
        if let Some(b64) = o.get("bodyBase64").and_then(|v| v.as_str()) {
            params.insert("bodyBase64".to_string(), Value::String(b64.to_string()));
        }
        if let Some(body_json) = o.get("bodyJson").filter(|v| !v.is_null()) {
            if let Ok(serialized) = serde_json::to_string(body_json) {
                params.insert("body".to_string(), Value::String(serialized));
                if !headers.keys().any(|k| k.eq_ignore_ascii_case("content-type")) {
                    headers.insert(
                        "Content-Type".to_string(),
                        Value::String("application/json".to_string()),
                    );
                }
            }
        }
        if let Some(body_form) = o.get("bodyForm").and_then(|v| v.as_object()) {
            let encoded = body_form
                .iter()
                .map(|(k, v)| {
                    let vs = match v {
                        Value::String(s) => s.clone(),
                        other => other.to_string(),
                    };
                    format!("{}={}", encode_form_component(k), encode_form_component(&vs))
                })
                .collect::<Vec<_>>()
                .join("&");
            params.insert("body".to_string(), Value::String(encoded));
            headers.insert(
                "Content-Type".to_string(),
                Value::String("application/x-www-form-urlencoded".to_string()),
            );
        }
    }

    params.insert("headers".to_string(), Value::Object(headers));
    Value::Object(params)
}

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

        let html_select_fn = FunctionObjectBuilder::new(
            context.realm(),
            NativeFunction::from_fn_ptr(|_this, args, ctx| {
                let html = args
                    .get(0)
                    .and_then(|v| v.to_string(ctx).ok())
                    .map(|s| s.to_std_string_escaped())
                    .unwrap_or_default();
                let css = args
                    .get(1)
                    .and_then(|v| v.to_string(ctx).ok())
                    .map(|s| s.to_std_string_escaped())
                    .unwrap_or_default();
                Ok(JsValue::from(JsString::from(html_select_json(&html, &css))))
            }),
        )
        .name(js_string!("__qjsHtmlSelect"))
        .length(2)
        .build();

        context
            .register_global_property(
                js_string!("__qjsHtmlSelect"),
                html_select_fn,
                Attribute::all(),
            )
            .map_err(|e| json!({ "returnValue": false, "ok": false, "code": "boot_error", "error": format!("register __qjsHtmlSelect: {e}") }))?;

        let sleep_fn = FunctionObjectBuilder::new(
            context.realm(),
            NativeFunction::from_fn_ptr(|_this, args, ctx| {
                let ms = args
                    .get(0)
                    .and_then(|v| v.to_number(ctx).ok())
                    .unwrap_or(0.0)
                    .clamp(0.0, 3000.0) as u64;
                if ms > 0 {
                    std::thread::sleep(Duration::from_millis(ms));
                }
                Ok(JsValue::undefined())
            }),
        )
        .name(js_string!("__qjsSleep"))
        .length(1)
        .build();

        context
            .register_global_property(js_string!("__qjsSleep"), sleep_fn, Attribute::all())
            .map_err(|e| json!({ "returnValue": false, "ok": false, "code": "boot_error", "error": format!("register __qjsSleep: {e}") }))?;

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

    let caller_manifest = setup.get("manifest").cloned().unwrap_or_else(|| json!({}));
    let mut cookie_jar = jar_from_value(&jar);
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
                    &mut cookie_jar,
                    &caller_manifest,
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
    cookie_jar: &mut HashMap<String, HashMap<String, String>>,
    caller_manifest: &Value,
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
    let mut browser_requested = false;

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
                        let code = if browser_requested {
                            "needs_webview"
                        } else {
                            msg["code"].as_str().unwrap_or("error")
                        };
                        return json!({
                            "returnValue": false,
                            "ok": false,
                            "code": code,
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
                            let rem = deadline
                                .saturating_duration_since(Instant::now())
                                .as_millis() as u64;
                            let fetch_params = build_plugin_fetch_params(
                                ask_args,
                                cookie_jar,
                                req.allow_lan,
                                rem,
                            );
                            let req_url = fetch_params["url"].as_str().unwrap_or("").to_string();
                            let resp = req
                                .handle
                                .block_on(plugin_fetch::plugin_fetch(&req.dns, &fetch_params));
                            let final_url = resp["url"].as_str().unwrap_or(&req_url);
                            absorb_cookies(cookie_jar, resp.get("setCookies"), final_url);
                            let answer = json!({
                                "opentvPlugin": 1,
                                "kind": "answer",
                                "id": ask_id,
                                "value": resp,
                                "jar": jar_to_value(cookie_jar)
                            });
                            if let Err(e) = deliver(context, &answer) {
                                return json!({ "returnValue": false, "ok": false, "code": "deliver_error", "error": e });
                            }
                        }
                        "storageSet" | "storageRemove" | "cookiesClear" => {
                            if op == "cookiesClear" {
                                let dom = ask_args["domain"].as_str().unwrap_or("").trim();
                                if dom.is_empty() {
                                    cookie_jar.clear();
                                } else {
                                    let h = cookie_host_from(dom);
                                    cookie_jar.retain(|k, _| {
                                        !(k == &h || h.ends_with(&format!(".{k}")))
                                    });
                                }
                            }
                            storage_ops.push(json!({ "op": op, "args": ask_args }));
                            let answer = json!({
                                "opentvPlugin": 1,
                                "kind": "answer",
                                "id": ask_id,
                                "value": { "ok": true },
                                "jar": jar_to_value(cookie_jar)
                            });
                            let _ = deliver(context, &answer);
                        }
                        "pluginCall" => {
                            let door = ask_args["door"].as_str().unwrap_or("").trim();
                            let fn_name = ask_args["fn"].as_str().unwrap_or("").trim();
                            let door_args = ask_args.get("args").cloned().unwrap_or(Value::Null);
                            // Prevent recursive door loops and validate identifiers.
                            if key.starts_with("door:") || !is_valid_ident(door) || !is_valid_ident(fn_name) {
                                let answer = json!({
                                    "opentvPlugin": 1,
                                    "kind": "answer",
                                    "id": ask_id,
                                    "code": "provider_missing",
                                    "error": "Puerta no válida"
                                });
                                let _ = deliver(context, &answer);
                                continue;
                            }
                            let door_res = req.handle.block_on(async {
                                let (helper_key, helper_code, helper_manifest) =
                                    fetch_approved_door_source(&req.dns, caller_manifest, door).await?;
                                let rem = deadline
                                    .saturating_duration_since(Instant::now())
                                    .as_millis() as u64;
                                let proto_fn = format!("proto_{door}_{fn_name}");
                                let res = Box::pin(run_plugin_call(
                                    &req.dns,
                                    &json!({
                                        "key": helper_key,
                                        "code": helper_code,
                                        "fn": proto_fn,
                                        "args": [door_args],
                                        "setup": { "manifest": helper_manifest, "appVersion": "3.0.1" },
                                        "allowLan": false,
                                        "timeoutMs": rem.clamp(3_000, 30_000)
                                    }),
                                ))
                                .await;
                                if res["ok"].as_bool() == Some(true) {
                                    Ok(res["value"].clone())
                                } else {
                                    Err((
                                        res["code"].as_str().unwrap_or("error").to_string(),
                                        res["error"].as_str().unwrap_or("Error en plugin auxiliar").to_string(),
                                    ))
                                }
                            });
                            let answer = match door_res {
                                Ok(val) => json!({
                                    "opentvPlugin": 1,
                                    "kind": "answer",
                                    "id": ask_id,
                                    "value": val,
                                    "jar": jar_to_value(cookie_jar)
                                }),
                                Err((code, err)) if code == "needs_webview" => {
                                    return json!({
                                        "returnValue": false,
                                        "ok": false,
                                        "code": "needs_webview",
                                        "error": err
                                    });
                                }
                                Err((code, err)) => json!({
                                    "opentvPlugin": 1,
                                    "kind": "answer",
                                    "id": ask_id,
                                    "code": code,
                                    "error": err,
                                    "jar": jar_to_value(cookie_jar)
                                }),
                            };
                            if let Err(e) = deliver(context, &answer) {
                                return json!({ "returnValue": false, "ok": false, "code": "deliver_error", "error": e });
                            }
                        }
                        "browser" => {
                            // Do NOT abort the entire plugin call: let resolvers skip browser-only
                            // embed hosts and continue resolving all fast HTTP hosts. If the whole
                            // call ends up failing, we return `needs_webview` so the host falls back.
                            browser_requested = true;
                            let answer = json!({
                                "opentvPlugin": 1,
                                "kind": "answer",
                                "id": ask_id,
                                "code": "unavailable",
                                "error": "Navegador no disponible en motor nativo",
                                "jar": jar_to_value(cookie_jar)
                            });
                            let _ = deliver(context, &answer);
                        }
                        "tmdb" => {
                            return json!({
                                "returnValue": false,
                                "ok": false,
                                "code": "needs_webview",
                                "error": "Operación 'tmdb' requiere navegador sandbox"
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
    async fn signals_needs_webview_for_browser_calls() {
        let dns = Dnsx::new();
        let code = r#"
            export async function resolve(ref) {
                return await kino.browser.page(ref);
            }
        "#;
        let res = run_plugin_call(
            &dns,
            &json!({
                "key": "browser-plugin",
                "code": code,
                "fn": "resolve",
                "args": ["https://example.com/e/1"]
            }),
        )
        .await;
        assert_eq!(res["ok"], json!(false));
        assert_eq!(res["code"], json!("needs_webview"));
    }

    #[tokio::test]
    async fn supports_html_select_and_fetch_opts_unwrapping() {
        let dns = Dnsx::new();
        let code = r#"
            export async function search(q) {
                const html = '<div class="card"><a href="/pelicula/123" data-year="2024">Inception</a></div>';
                const links = kino.html.select(html, 'div.card a');
                return links.map((a) => ({ title: a.text, ref: a.attrs.href, year: a.attrs['data-year'] }));
            }
        "#;
        let res = run_plugin_call(
            &dns,
            &json!({
                "key": "html-select-plugin",
                "code": code,
                "fn": "search",
                "args": [{ "query": "Inception" }]
            }),
        )
        .await;
        assert_eq!(res["ok"], json!(true), "res={res}");
        assert_eq!(res["value"][0]["title"], json!("Inception"));
        assert_eq!(res["value"][0]["ref"], json!("/pelicula/123"));
        assert_eq!(res["value"][0]["year"], json!("2024"));

        // Verify `build_plugin_fetch_params` unwraps opts, bodyForm, headers & cookies cleanly.
        let mut jar = HashMap::new();
        absorb_cookies(&mut jar, Some(&json!(["sid=abc123; Path=/; HttpOnly"])), "https://site.example/login");
        let built = build_plugin_fetch_params(
            &json!({
                "url": "https://site.example/api/search",
                "opts": {
                    "method": "POST",
                    "headers": { "Referer": "https://site.example/" },
                    "bodyForm": { "q": "dune 2", "page": 1 },
                    "redirect": "manual"
                }
            }),
            &jar,
            false,
            10_000,
        );
        assert_eq!(built["method"], json!("POST"));
        assert_eq!(built["redirect"], json!("manual"));
        assert_eq!(built["headers"]["Referer"], json!("https://site.example/"));
        assert_eq!(built["headers"]["Cookie"], json!("sid=abc123"));
        assert_eq!(built["headers"]["Content-Type"], json!("application/x-www-form-urlencoded"));
        assert!(built["body"].as_str().unwrap().contains("q=dune+2"));
    }

    #[tokio::test]
    #[ignore]
    async fn live_smoke_real_catalog_plugins() {
        let dns = Dnsx::new();
        let http = reqwest::Client::new();
        for (id, base) in [
            ("cuevana_pro", "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-cuevanapro/HEAD"),
            ("pelispedia", "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-pelispedia/HEAD"),
            ("framextv_plus", "https://raw.githubusercontent.com/syberia1/frametv/HEAD"),
            ("cinehd_plus", "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-cinehdplus/HEAD"),
            ("sololatino", "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-sololatino/HEAD"),
            ("serieskao", "https://raw.githubusercontent.com/xuper-plugin/kino-plugin-serieskao/HEAD"),
            ("pelispanda", "https://raw.githubusercontent.com/baskettv23/Pelispanda/HEAD"),
        ] {
            let Ok(m_resp) = http.get(format!("{base}/kino-plugin.json")).send().await else {
                println!("[{id}] manifest download failed");
                continue;
            };
            let manifest: Value = m_resp.json().await.unwrap_or_else(|_| json!({}));
            let entry = manifest["entry"].as_str().unwrap_or("plugin.js");
            let Ok(c_resp) = http.get(format!("{base}/{entry}")).send().await else {
                println!("[{id}] code download failed");
                continue;
            };
            let code = c_resp.text().await.unwrap_or_default();
            let loaded = run_plugin_call(&dns, &json!({
                "key": id,
                "code": code,
                "fn": "__load_only",
                "setup": { "manifest": manifest, "appVersion": "3.0.1" }
            })).await;
            println!("[{id}] load => ok={} names={} err={}", loaded["ok"], loaded["names"], loaded["error"]);
            if loaded["ok"].as_bool() != Some(true) {
                continue;
            }

            let search = run_plugin_call(&dns, &json!({
                "key": id,
                "code": code,
                "fn": "search",
                "setup": { "manifest": manifest, "appVersion": "3.0.1" },
                "args": [{ "q": "Inception", "query": "Inception", "type": "movie", "kind": "movie", "year": 2010 }],
                "timeoutMs": 15_000
            })).await;
            let count = search["value"].as_array().map(|a| a.len())
                .or_else(|| search["value"]["items"].as_array().map(|a| a.len()))
                .or_else(|| search["value"]["results"].as_array().map(|a| a.len()))
                .unwrap_or(0);
            println!("[{id}] search => ok={} count={} code={} err={}", search["ok"], count, search["code"], search["error"]);
            if let Some(first_ref) = search["value"]
                .as_array()
                .and_then(|a| a.first())
                .or_else(|| search["value"]["items"].as_array().and_then(|a| a.first()))
                .or_else(|| search["value"]["results"].as_array().and_then(|a| a.first()))
                .and_then(|it| it["ref"].as_str().or_else(|| it["id"].as_str()).or_else(|| it["url"].as_str()))
            {
                let resolved = run_plugin_call(&dns, &json!({
                    "key": id,
                    "code": code,
                    "fn": "resolve",
                    "setup": { "manifest": manifest, "appVersion": "3.0.1" },
                    "args": [first_ref],
                    "timeoutMs": 20_000
                })).await;
                println!("[{id}] resolve({first_ref}) => ok={} code={} err={} val_preview={}",
                    resolved["ok"], resolved["code"], resolved["error"],
                    resolved["value"].to_string().chars().take(200).collect::<String>());
            }
        }
        release_all_workers();
    }

    #[tokio::test]
    #[ignore]
    async fn live_smoke_anime_plugins() {
        let dns = Dnsx::new();
        let http = reqwest::Client::new();
        for (id, base) in [
            ("animeav1", "https://raw.githubusercontent.com/LifReizei/K-Av1/HEAD"),
            ("latanime", "https://raw.githubusercontent.com/sonny-debug12/latanime-kino/HEAD"),
            ("monoschinos", "https://raw.githubusercontent.com/syberia1/MonosChinos/HEAD"),
        ] {
            let t0 = std::time::Instant::now();
            let Ok(m_resp) = http.get(format!("{base}/kino-plugin.json")).send().await else {
                println!("[{id}] manifest download failed");
                continue;
            };
            let manifest: Value = m_resp.json().await.unwrap_or_else(|_| json!({}));
            let entry = manifest["entry"].as_str().unwrap_or("plugin.js");
            let Ok(c_resp) = http.get(format!("{base}/{entry}")).send().await else {
                println!("[{id}] code download failed");
                continue;
            };
            let code = c_resp.text().await.unwrap_or_default();
            let loaded = run_plugin_call(&dns, &json!({
                "key": id,
                "code": code,
                "fn": "__load_only",
                "setup": { "manifest": manifest, "appVersion": "3.0.1" }
            })).await;
            println!("[{id}] load ({}ms) => ok={} names={} err={}", t0.elapsed().as_millis(), loaded["ok"], loaded["names"], loaded["error"]);
            if loaded["ok"].as_bool() != Some(true) {
                continue;
            }

            let t1 = std::time::Instant::now();
            let search = run_plugin_call(&dns, &json!({
                "key": id,
                "code": code,
                "fn": "search",
                "setup": { "manifest": manifest, "appVersion": "3.0.1" },
                "args": [{ "q": "Solo Leveling", "query": "Solo Leveling", "type": "anime", "kind": "series", "year": 2024 }],
                "timeoutMs": 15_000
            })).await;
            let items = search["value"].as_array()
                .or_else(|| search["value"]["items"].as_array())
                .or_else(|| search["value"]["results"].as_array());
            let count = items.map(|a| a.len()).unwrap_or(0);
            println!("[{id}] search ({}ms) => ok={} count={} err={}", t1.elapsed().as_millis(), search["ok"], count, search["error"]);

            let Some(first_ref) = items.and_then(|a| a.first()).and_then(|it| {
                it["ref"].as_str().or_else(|| it["id"].as_str()).or_else(|| it["url"].as_str())
            }) else {
                continue;
            };
            let t2 = std::time::Instant::now();
            let eps = run_plugin_call(&dns, &json!({
                "key": id,
                "code": code,
                "fn": "episodes",
                "setup": { "manifest": manifest, "appVersion": "3.0.1" },
                "args": [first_ref],
                "timeoutMs": 15_000
            })).await;
            let ep_list = eps["value"].as_array()
                .or_else(|| eps["value"]["episodes"].as_array())
                .or_else(|| eps["value"]["seasons"].as_array().and_then(|s| s.first()).and_then(|s| s["episodes"].as_array()));
            let ep_count = ep_list.map(|a| a.len()).unwrap_or(0);
            println!("[{id}] episodes({first_ref}, {}ms) => ok={} count={} err={}", t2.elapsed().as_millis(), eps["ok"], ep_count, eps["error"]);

            let ep_ref = ep_list.and_then(|a| a.first()).and_then(|e| {
                e["ref"].as_str().or_else(|| e["id"].as_str()).or_else(|| e["url"].as_str())
            }).unwrap_or(first_ref);
            let t3 = std::time::Instant::now();
            let resolved = run_plugin_call(&dns, &json!({
                "key": id,
                "code": code,
                "fn": "resolve",
                "setup": { "manifest": manifest, "appVersion": "3.0.1" },
                "args": [ep_ref],
                "timeoutMs": 20_000
            })).await;
            println!("[{id}] resolve({ep_ref}, {}ms) => ok={} code={} err={} val_preview={}",
                t3.elapsed().as_millis(), resolved["ok"], resolved["code"], resolved["error"],
                resolved["value"].to_string().chars().take(280).collect::<String>());
        }
        release_all_workers();
    }
}
