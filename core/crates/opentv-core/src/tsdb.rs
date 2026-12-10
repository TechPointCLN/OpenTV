//! The Subtitle Database (https://thesubtitledb.org) — free, no API key.
//!
//! It indexes subtitles by IMDb/TMDB id, scene release name and info hash, and returns
//! release names, FPS and duration alongside every file. That metadata is what lets the
//! player pick the subtitle that matches the video instead of the first one in the list.
//!
//! Only Spanish (Latin American and Spain) and English are requested: the app never shows
//! the long tail of languages, which also keeps the response small on a 1 GB Fire TV.

use std::collections::HashMap;
use std::sync::Arc;
use std::time::{Duration, Instant};

use serde_json::{json, Value};
use tokio::sync::RwLock;

const API: &str = "https://api.thesubtitledb.org";
/// Per-language page. The API returns English first when several languages are mixed, so
/// Spanish is queried separately; 12 per language is plenty for 3 + 3 + 3 after ranking.
const PAGE_LIMIT: u64 = 12;
const REQUEST_TIMEOUT: Duration = Duration::from_secs(7);
const CACHE_TTL: Duration = Duration::from_secs(15 * 60);
const CACHE_MAX: usize = 120;

#[derive(Clone)]
pub struct Tsdb {
    client: reqwest::Client,
    /// URL -> (fetched at, answer). Reopening the same episode does not hit the network again.
    cache: Arc<RwLock<HashMap<String, (Instant, Value)>>>,
}

impl Tsdb {
    pub fn new(client: reqwest::Client) -> Self {
        Self {
            client,
            cache: Arc::new(RwLock::new(HashMap::new())),
        }
    }

    /// `tsdbSearch` RPC: `{imdbId, kind: "movie"|"series", season?, episode?, release?}`.
    /// Always answers `{available: true, subtitles: [...]}` on a valid id; network errors
    /// answer an empty list so a slow third party never blocks the player.
    pub async fn search(&self, params: &Value) -> Value {
        let imdb = params["imdbId"].as_str().unwrap_or("").trim();
        if !imdb.starts_with("tt") || imdb.len() < 7 {
            return json!({ "available": true, "subtitles": [] });
        }
        let kind = params["kind"].as_str().unwrap_or("movie");
        let season = params["season"].as_u64().unwrap_or(0);
        let episode = params["episode"].as_u64().unwrap_or(0);
        let release = params["release"].as_str().unwrap_or("").trim();
        let imdb_es = build_url(imdb, kind, season, episode, "", "ea,es");
        let imdb_en = build_url(imdb, kind, season, episode, "", "en");
        let (first_es, first_en) = if release.is_empty() {
            (imdb_es.clone(), imdb_en.clone())
        } else {
            (
                build_url(imdb, kind, season, episode, release, "ea,es"),
                build_url(imdb, kind, season, episode, release, "en"),
            )
        };
        let cache_key = format!("{first_es}|{first_en}|{imdb_es}|{imdb_en}");

        if let Some((at, cached)) = self.cache.read().await.get(&cache_key) {
            if at.elapsed() < CACHE_TTL {
                return cached.clone();
            }
        }

        let mut result = self.fetch_pair(&first_es, &first_en).await;
        // A generic name (`stream.mp4`), a release TSDB does not index, or a release with
        // only English files: fall back to the IMDb lookup so Spanish is not lost.
        let has_spanish = result["subtitles"].as_array().is_some_and(|items| {
            items
                .iter()
                .any(|s| matches!(s["lang"].as_str(), Some("ea" | "es")))
        });
        if !release.is_empty() && !has_spanish {
            result = self.fetch_pair(&imdb_es, &imdb_en).await;
        }
        if result["subtitles"].as_array().is_some_and(|a| !a.is_empty()) {
            let mut cache = self.cache.write().await;
            if cache.len() >= CACHE_MAX {
                cache.clear();
            }
            cache.insert(cache_key, (Instant::now(), result.clone()));
        }
        result
    }

    async fn fetch_pair(&self, spanish_url: &str, english_url: &str) -> Value {
        let (spanish, english) = tokio::join!(self.fetch(spanish_url), self.fetch(english_url));
        let mut subtitles = Vec::new();
        for answer in [spanish, english] {
            if let Some(items) = answer["subtitles"].as_array() {
                subtitles.extend(items.iter().cloned());
            }
        }
        // The two pages can repeat a file; keep the first copy only.
        let mut seen = std::collections::HashSet::new();
        subtitles.retain(|s| {
            s["url"]
                .as_str()
                .map(|u| seen.insert(u.to_string()))
                .unwrap_or(false)
        });
        json!({ "available": true, "subtitles": subtitles })
    }

    async fn fetch(&self, url: &str) -> Value {
        let response = self
            .client
            .get(url)
            .timeout(REQUEST_TIMEOUT)
            .header("User-Agent", "OpenTV/3.0 (+https://github.com/EdgarLeonArchuleta19/OpenTV)")
            .header("Accept", "application/json")
            .send()
            .await;
        let Ok(response) = response else {
            return json!({ "available": true, "subtitles": [] });
        };
        if !response.status().is_success() {
            return json!({ "available": true, "subtitles": [] });
        }
        let Ok(body) = response.json::<Value>().await else {
            return json!({ "available": true, "subtitles": [] });
        };
        let subtitles = parse_subtitles(&body, PAGE_LIMIT as usize);
        json!({ "available": true, "subtitles": subtitles })
    }
}

/// `by-releasename` is the best lookup when the active source exposes a file name: the
/// API resolves the exact scene release and ranks its subtitles by match. Otherwise the
/// IMDb id plus season/episode is the only stable lookup.
fn build_url(imdb: &str, kind: &str, season: u64, episode: u64, release: &str, lang: &str) -> String {
    let series = kind == "series" && season > 0;
    let drill = if series {
        if episode > 0 {
            format!("/season/{season}/episode/{episode}")
        } else {
            format!("/season/{season}")
        }
    } else {
        String::new()
    };
    let mut query = url::form_urlencoded::Serializer::new(String::new());
    query.append_pair("lang", lang);
    query.append_pair("limit", &PAGE_LIMIT.to_string());
    if !release.is_empty() {
        query.append_pair("release", release);
    }
    let path = if release.is_empty() {
        format!("/v1/by-imdb/{imdb}{drill}")
    } else {
        format!("/v1/by-releasename{drill}")
    };
    format!("{API}{path}?{}", query.finish())
}

/// Keeps only text subtitles in the three wanted languages, with the metadata the
/// player needs to rank them. Image formats and hearing-impaired files are skipped:
/// the app has no OCR and the viewer asked for normal dialogue subtitles.
fn parse_subtitles(body: &Value, limit: usize) -> Vec<Value> {
    let mut out = Vec::new();
    let Some(items) = body["subtitles"]["items"].as_array() else {
        return out;
    };
    for item in items {
        if out.len() >= limit {
            break;
        }
        if item["hearing_impaired"].as_bool() == Some(true) {
            continue;
        }
        let format = item["format"].as_str().unwrap_or("").to_ascii_lowercase();
        if !matches!(format.as_str(), "srt" | "vtt" | "ass" | "ssa") {
            continue;
        }
        let id = item["id"].as_u64().unwrap_or(0);
        let url = item["download_url"].as_str().unwrap_or("").trim();
        if id == 0 || !url.starts_with("https://") {
            continue;
        }
        let lang = match item["language"].as_str().unwrap_or("").to_ascii_lowercase().as_str() {
            "ea" => "ea",
            "es" | "sp" => "es",
            "en" => "en",
            _ => continue,
        };
        let release = item["release_name"].as_str().unwrap_or("").trim();
        let label = match lang {
            "ea" => "Español latino",
            "es" => "Español",
            _ => "Inglés",
        };
        let mut label = label.to_string();
        if !release.is_empty() {
            let short: String = release.chars().take(70).collect();
            label.push_str(" · ");
            label.push_str(&short);
        }
        out.push(json!({
            "id": format!("tsdb_{id}"),
            "url": url,
            "lang": lang,
            "label": label,
            "release": release,
            "fps": item["fps"].as_f64(),
            "durationSec": item["duration_s"].as_f64(),
            "format": format,
        }));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_imdb_and_release_urls() {
        let movie = build_url("tt0133093", "movie", 0, 0, "", "ea,es");
        assert!(movie.contains("/v1/by-imdb/tt0133093?"));
        assert!(movie.contains("lang=ea%2Ces") || movie.contains("lang=ea,es"));

        let episode = build_url("tt0903747", "series", 1, 2, "", "en");
        assert!(episode.contains("/v1/by-imdb/tt0903747/season/1/episode/2?"));
        assert!(episode.contains("lang=en"));

        let release = build_url(
            "tt0903747",
            "series",
            1,
            2,
            "Breaking.Bad.S01E02.720p.HDTV.x264-BiA",
            "ea,es",
        );
        assert!(release.contains("/v1/by-releasename/season/1/episode/2?"));
        assert!(release.contains("release=Breaking.Bad.S01E02.720p.HDTV.x264-BiA"));
    }

    #[test]
    fn keeps_only_wanted_languages_and_text_formats() {
        let body = json!({
            "subtitles": { "items": [
                { "id": 1, "language": "ea", "format": "srt", "download_url": "https://api.thesubtitledb.org/get/1", "release_name": "Movie.1080p", "fps": 23.976, "duration_s": 7200.0, "hearing_impaired": false },
                { "id": 2, "language": "es", "format": "srt", "download_url": "https://api.thesubtitledb.org/get/2", "release_name": "Movie.720p", "fps": 25.0, "duration_s": 7200.0, "hearing_impaired": false },
                { "id": 3, "language": "en", "format": "srt", "download_url": "https://api.thesubtitledb.org/get/3", "release_name": "Movie.1080p", "fps": 23.976, "duration_s": 7200.0, "hearing_impaired": true },
                { "id": 4, "language": "fr", "format": "srt", "download_url": "https://api.thesubtitledb.org/get/4", "release_name": "Movie", "fps": 25.0, "duration_s": 7200.0, "hearing_impaired": false },
                { "id": 5, "language": "en", "format": "srt", "download_url": "https://api.thesubtitledb.org/get/5", "release_name": "Movie.720p", "fps": 25.0, "duration_s": 7200.0, "hearing_impaired": false }
            ] }
        });
        let out = parse_subtitles(&body, 20);
        assert_eq!(out.len(), 3);
        assert_eq!(out[0]["lang"], "ea");
        assert_eq!(out[1]["lang"], "es");
        assert_eq!(out[2]["lang"], "en");
        assert_eq!(out[2]["fps"], 25.0);
    }

    #[tokio::test]
    #[ignore = "live network"]
    async fn live_search_returns_spanish_and_english_for_matrix() {
        let tsdb = Tsdb::new(reqwest::Client::new());
        let out = tsdb
            .search(&json!({ "imdbId": "tt0133093", "kind": "movie" }))
            .await;
        let items = out["subtitles"].as_array().expect("subtitles array");
        assert!(items.iter().any(|s| s["lang"] == "ea" || s["lang"] == "es"));
        assert!(items.iter().any(|s| s["lang"] == "en"));
    }
}
