//! Automatic subtitle synchronization (`ffsubsync`-style) in pure Rust.
//!
//! Works in two modes with zero AI model downloads and minimal memory:
//! 1. **PC (`mediaUrl` + bundled FFmpeg):** extracts ~45–60 s of 8 kHz mono PCM from the active
//!    stream around the current playback timestamp, computes 20 ms speech-energy frames, and
//!    cross-correlates speech activity against the SRT/VTT cue intervals.
//! 2. **Android / Fire TV (`speechFrames`):** accepts lightweight 20 ms RMS energy frames captured
//!    live by Media3's `VoiceEnergyAudioProcessor` (< 16 KB buffer) and runs the exact same
//!    cross-correlation via JNI in < 3 ms.
//!
//! Sign convention matches OpenTV's `subDelayMs`:
//! - `offset_ms > 0`: audio speech happens LATER than the subtitle → delay subtitles (`+offset_ms`).
//! - `offset_ms < 0`: audio speech happens EARLIER than the subtitle → advance subtitles (`-offset_ms`).

use std::collections::HashMap;
use std::path::Path;
use std::process::Stdio;
use std::time::Duration;

use serde::{Deserialize, Serialize};
use tokio::process::Command;

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct SyncResult {
    #[serde(rename = "offsetMs")]
    pub offset_ms: i64,
    pub confidence: f32,
    #[serde(rename = "speechRatio")]
    pub speech_ratio: f32,
}

/// Parses SRT / WebVTT timestamp lines (`HH:MM:SS,mmm --> HH:MM:SS,mmm` or `MM:SS.mmm`)
/// into `(start_ms, end_ms)` pairs.
pub fn parse_cues_ms(text: &str) -> Vec<(i64, i64)> {
    let mut out = Vec::new();
    for line in text.lines() {
        let trimmed = line.trim();
        let Some((lhs, rhs)) = trimmed.split_once("-->") else {
            continue;
        };
        let Some(start) = parse_ts_ms(lhs.trim()) else {
            continue;
        };
        // VTT lines may have cue settings after the end timestamp (e.g. `align:middle`).
        let end_tok = rhs.trim().split_whitespace().next().unwrap_or("");
        let Some(end) = parse_ts_ms(end_tok) else {
            continue;
        };
        if end > start {
            out.push((start, end));
        }
    }
    out
}

fn parse_ts_ms(raw: &str) -> Option<i64> {
    let clean = raw.trim().replace(',', ".");
    let parts: Vec<&str> = clean.split(':').collect();
    let (h, m, s_part) = match parts.len() {
        3 => (parts[0].parse::<i64>().ok()?, parts[1].parse::<i64>().ok()?, parts[2]),
        2 => (0i64, parts[0].parse::<i64>().ok()?, parts[1]),
        _ => return None,
    };
    let (sec, ms) = match s_part.split_once('.') {
        Some((s, frac)) => {
            let sec = s.parse::<i64>().ok()?;
            let mut f = frac.chars().take(3).collect::<String>();
            while f.len() < 3 {
                f.push('0');
            }
            (sec, f.parse::<i64>().ok()?)
        }
        None => (s_part.parse::<i64>().ok()?, 0),
    };
    if !(0..60).contains(&m) || !(0..60).contains(&sec) || !(0..1000).contains(&ms) || h < 0 {
        return None;
    }
    Some(((h * 3600 + m * 60 + sec) * 1000) + ms)
}

/// Converts 16-bit signed little-endian mono PCM (at `sample_rate` Hz) into RMS energy
/// frames of `frame_ms` milliseconds each.
pub fn pcm_s16le_to_rms_frames(pcm: &[u8], sample_rate: u32, frame_ms: u32) -> Vec<f32> {
    let samples_per_frame = ((sample_rate as usize) * (frame_ms as usize) / 1000).max(1);
    let bytes_per_frame = samples_per_frame * 2;
    let count = pcm.len() / bytes_per_frame;
    let mut frames = Vec::with_capacity(count);
    for f in 0..count {
        let base = f * bytes_per_frame;
        let mut sum_sq = 0.0f64;
        for i in 0..samples_per_frame {
            let lo = pcm[base + i * 2];
            let hi = pcm[base + i * 2 + 1];
            let s = i16::from_le_bytes([lo, hi]) as f64 / 32768.0;
            sum_sq += s * s;
        }
        frames.push((sum_sq / samples_per_frame as f64).sqrt() as f32);
    }
    frames
}

/// Builds an adaptive binary speech-activity mask from RMS energy frames.
/// Uses a dynamic percentile threshold + 100 ms morphological closing so brief pauses
/// between syllables stay joined like subtitle lines.
fn build_speech_mask(rms: &[f32], frame_ms: i64) -> Vec<u8> {
    if rms.is_empty() {
        return Vec::new();
    }
    let mut sorted: Vec<f32> = rms.iter().copied().filter(|v| v.is_finite() && *v >= 0.0).collect();
    if sorted.is_empty() {
        return vec![0; rms.len()];
    }
    sorted.sort_by(|a, b| a.total_cmp(b));
    let p20 = sorted[(sorted.len() as f32 * 0.20) as usize];
    let p85 = sorted[((sorted.len() as f32 * 0.85) as usize).min(sorted.len() - 1)];
    if p85 < 0.002 {
        // Near-silent window.
        return vec![0; rms.len()];
    }
    let thresh = (p20 + (p85 - p20) * 0.30).max(0.006);
    let mut mask: Vec<u8> = rms.iter().map(|&v| if v >= thresh { 1 } else { 0 }).collect();

    // Bridge short gaps (<= 120 ms) between words/syllables.
    let bridge = (120 / frame_ms.max(1)) as usize;
    if bridge > 0 && mask.len() > bridge + 2 {
        let mut i = 0;
        while i < mask.len() {
            if mask[i] == 1 {
                let mut j = i + 1;
                while j < mask.len() && mask[j] == 0 && (j - i) <= bridge + 1 {
                    j += 1;
                }
                if j < mask.len() && mask[j] == 1 && (j - i) <= bridge + 1 {
                    for slot in &mut mask[i..j] {
                        *slot = 1;
                    }
                }
                i = j;
            } else {
                i += 1;
            }
        }
    }
    mask
}

/// Computes the optimal subtitle delay (`offset_ms`) by cross-correlating speech activity
/// against subtitle cue intervals over `[-max_shift_ms, +max_shift_ms]`.
pub fn compute_offset_ms(
    speech_frames: &[f32],
    frame_ms: i64,
    window_start_ms: i64,
    cues: &[(i64, i64)],
    max_shift_ms: i64,
) -> Result<SyncResult, String> {
    let step_ms = frame_ms.clamp(10, 100);
    if speech_frames.len() < 150 {
        return Err("Se necesita al menos 3 segundos de audio para sincronizar".to_string());
    }
    if cues.is_empty() {
        return Err("El subtítulo no tiene líneas de tiempo válidas".to_string());
    }

    let speech = build_speech_mask(speech_frames, step_ms);
    let speech_ones: usize = speech.iter().map(|&b| b as usize).sum();
    let speech_ratio = speech_ones as f32 / speech.len() as f32;
    if speech_ratio < 0.04 || speech_ratio > 0.96 {
        return Err("No se detectó suficiente contraste de diálogo en esta escena; intenta en un tramo con voces".to_string());
    }

    let max_shift = max_shift_ms.clamp(1_000, 30_000);
    let pad_frames = (max_shift / step_ms) as usize + 2;
    let total_sub_frames = speech.len() + 2 * pad_frames;
    let sub_origin_ms = window_start_ms - (pad_frames as i64) * step_ms;

    let mut sub_mask = vec![0u8; total_sub_frames];
    let mut sub_ones_in_range = 0usize;
    for &(s, e) in cues {
        let start_idx = ((s - sub_origin_ms) / step_ms).max(0) as usize;
        let end_idx = (((e - sub_origin_ms) / step_ms) + 1).clamp(0, total_sub_frames as i64) as usize;
        if start_idx < end_idx && start_idx < total_sub_frames {
            for slot in &mut sub_mask[start_idx..end_idx] {
                if *slot == 0 {
                    *slot = 1;
                    sub_ones_in_range += 1;
                }
            }
        }
    }

    if sub_ones_in_range < 10 {
        return Err("No hay subtítulos cerca de este minuto; intenta en una escena con diálogo".to_string());
    }

    // Score helper: Dice coefficient between `speech[t]` and `sub_mask[t + pad - shift_frames]`.
    // Positive shift_frames means speech occurs LATER than subtitle -> delay subtitle by +shift_ms.
    let eval_shift = |shift_frames: isize| -> f32 {
        let base = pad_frames as isize - shift_frames;
        if base < 0 || (base as usize) + speech.len() > sub_mask.len() {
            return 0.0;
        }
        let sub_slice = &sub_mask[(base as usize)..(base as usize + speech.len())];
        let mut inter = 0usize;
        let mut sub_sum = 0usize;
        for i in 0..speech.len() {
            let a = speech[i];
            let b = sub_slice[i];
            if b != 0 {
                sub_sum += 1;
                if a != 0 {
                    inter += 1;
                }
            }
        }
        let denom = speech_ones + sub_sum;
        if denom == 0 {
            0.0
        } else {
            (2.0 * inter as f32) / (denom as f32)
        }
    };

    // 1. Coarse scan every ~100 ms.
    let max_shift_frames = (max_shift / step_ms) as isize;
    let coarse_stride = ((100 / step_ms).max(1)) as isize;
    let mut best_shift = 0isize;
    let mut best_score = -1.0f32;
    let mut sum_scores = 0.0f32;
    let mut n_scores = 0usize;

    let mut sh = -max_shift_frames;
    while sh <= max_shift_frames {
        let sc = eval_shift(sh);
        sum_scores += sc;
        n_scores += 1;
        if sc > best_score {
            best_score = sc;
            best_shift = sh;
        }
        sh += coarse_stride;
    }

    // 2. Fine scan around best_shift at full `step_ms` resolution.
    let fine_lo = (best_shift - coarse_stride * 2).max(-max_shift_frames);
    let fine_hi = (best_shift + coarse_stride * 2).min(max_shift_frames);
    for fsh in fine_lo..=fine_hi {
        let sc = eval_shift(fsh);
        if sc > best_score {
            best_score = sc;
            best_shift = fsh;
        }
    }

    let mean_score = if n_scores > 0 { sum_scores / n_scores as f32 } else { 0.0 };
    let confidence = if mean_score > 0.001 {
        ((best_score - mean_score) / mean_score).clamp(0.0, 5.0)
    } else {
        0.0
    };

    if best_score < 0.14 || confidence < 0.12 {
        return Err("No se encontró una alineación clara en este tramo; intenta en una escena con más diálogo".to_string());
    }

    Ok(SyncResult {
        offset_ms: (best_shift as i64) * step_ms,
        confidence: (confidence * 100.0).round() / 100.0,
        speech_ratio: (speech_ratio * 100.0).round() / 100.0,
    })
}

async fn run_ffmpeg_extract(
    ffmpeg: &Path,
    media_url: &str,
    headers: &HashMap<String, String>,
    start_sec: f64,
    duration_sec: f64,
    fast_seek: bool,
) -> Result<Vec<u8>, String> {
    let mut cmd = Command::new(ffmpeg);
    cmd.stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .args(["-hide_banner", "-loglevel", "error", "-nostdin"])
        .args(["-protocol_whitelist", "file,http,https,tcp,tls,crypto,data,pipe"]);

    let is_loopback = media_url.starts_with("http://127.0.0.1:") || media_url.starts_with("http://localhost:");
    if !is_loopback && !headers.is_empty() && (media_url.starts_with("http://") || media_url.starts_with("https://")) {
        let mut h_str = String::new();
        for (k, v) in headers {
            if !k.contains('\r') && !k.contains('\n') && !v.contains('\r') && !v.contains('\n') {
                h_str.push_str(k);
                h_str.push_str(": ");
                h_str.push_str(v);
                h_str.push_str("\r\n");
            }
        }
        if !h_str.is_empty() {
            cmd.args(["-headers", &h_str]);
        }
    }

    if fast_seek && start_sec > 0.5 {
        cmd.args(["-ss", &format!("{start_sec:.2}")]);
    }
    cmd.args(["-i", media_url]);
    if !fast_seek && start_sec > 0.5 {
        cmd.args(["-ss", &format!("{start_sec:.2}")]);
    }
    cmd.args(["-t", &format!("{duration_sec:.2}")])
        .args(["-vn", "-sn", "-dn", "-ac", "1", "-ar", "8000", "-f", "s16le", "pipe:1"]);

    #[cfg(target_os = "windows")]
    {
        cmd.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
    }

    let output = tokio::time::timeout(Duration::from_secs(16), cmd.output())
        .await
        .map_err(|_| "Tiempo agotado analizando el audio del video".to_string())?
        .map_err(|e| format!("No se pudo ejecutar FFmpeg para sincronizar: {e}"))?;

    Ok(output.stdout)
}

/// Extracts up to `duration_sec` of mono 8 kHz PCM from `media_url` via bundled FFmpeg
/// and computes the subtitle offset.
pub async fn auto_sync_from_media(
    ffmpeg: &Path,
    media_url: &str,
    headers: &HashMap<String, String>,
    start_sec: f64,
    duration_sec: f64,
    cues: &[(i64, i64)],
    max_shift_ms: i64,
) -> Result<SyncResult, String> {
    let safe_start = start_sec.max(0.0);
    let safe_dur = duration_sec.clamp(15.0, 60.0);

    let mut pcm = run_ffmpeg_extract(ffmpeg, media_url, headers, safe_start, safe_dur, true).await?;
    // Some raw MPEG-TS / proxy streams reject fast input seeking (`-ss` before `-i`);
    // fall back to output seeking when near the beginning, or extract from 0s if needed.
    let mut effective_start = safe_start;
    if pcm.len() < 8000 * 2 * 4 && safe_start > 0.5 {
        if safe_start <= 90.0 {
            pcm = run_ffmpeg_extract(ffmpeg, media_url, headers, safe_start, safe_dur, false)
                .await
                .unwrap_or_default();
        }
        if pcm.len() < 8000 * 2 * 4 {
            effective_start = 0.0;
            pcm = run_ffmpeg_extract(ffmpeg, media_url, headers, 0.0, safe_dur.min(45.0), true)
                .await
                .unwrap_or_default();
        }
    }

    if pcm.len() < 8000 * 2 * 4 {
        return Err("No se pudo extraer suficiente audio de esta fuente".to_string());
    }

    let frames = pcm_s16le_to_rms_frames(&pcm, 8000, 20);
    compute_offset_ms(&frames, 20, (effective_start * 1000.0).round() as i64, cues, max_shift_ms)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn synthetic_dialogue(window_start_ms: i64, duration_ms: i64, frame_ms: i64, offset_ms: i64) -> (Vec<f32>, Vec<(i64, i64)>) {
        // 10 distinct dialogue lines spread across a 45 s window.
        let base_cues: Vec<(i64, i64)> = vec![
            (2_000, 4_200),
            (6_000, 8_800),
            (11_500, 13_400),
            (15_000, 18_200),
            (20_500, 22_000),
            (24_000, 27_500),
            (30_000, 32_100),
            (34_500, 37_000),
            (39_000, 41_500),
        ]
        .into_iter()
        .map(|(s, e)| (window_start_ms + s, window_start_ms + e))
        .collect();

        let n = (duration_ms / frame_ms) as usize;
        let mut rms = vec![0.002f32; n];
        for &(s, e) in &base_cues {
            // Audio speech happens at cue + offset_ms.
            let a_s = s + offset_ms;
            let a_e = e + offset_ms;
            let i0 = ((a_s - window_start_ms) / frame_ms).clamp(0, n as i64) as usize;
            let i1 = ((a_e - window_start_ms) / frame_ms).clamp(0, n as i64) as usize;
            if i0 < i1 {
                for slot in &mut rms[i0..i1] {
                    *slot = 0.25;
                }
            }
        }
        (rms, base_cues)
    }

    #[test]
    fn recovers_positive_and_negative_subtitle_offsets() {
        for expected in [0i64, 2_400, -3_200, 7_500] {
            let (rms, cues) = synthetic_dialogue(60_000, 45_000, 20, expected);
            let res = compute_offset_ms(&rms, 20, 60_000, &cues, 15_000).expect("sync should succeed");
            assert!(
                (res.offset_ms - expected).abs() <= 60,
                "expected {expected}ms, got {}ms",
                res.offset_ms
            );
        }
    }

    #[test]
    fn parses_srt_and_vtt_timestamps() {
        let srt = "1\n00:01:02,500 --> 00:01:05,250\nHola mundo\n\n2\n01:10.000 --> 01:12.500 align:middle\nPrueba\n";
        let cues = parse_cues_ms(srt);
        assert_eq!(cues, vec![(62_500, 65_250), (70_000, 72_500)]);
    }

    #[test]
    fn refuses_silent_audio_window() {
        let rms = vec![0.0001f32; 1000];
        let cues = vec![(1_000, 4_000), (6_000, 9_000)];
        assert!(compute_offset_ms(&rms, 20, 0, &cues, 10_000).is_err());
    }
}
