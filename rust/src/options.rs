//! Semua pengaturan yang dikirim Kotlin sebagai "kunci=nilai;...".
use std::collections::HashMap;

use crate::resize::{Fit, Kind, Resize};

#[derive(Clone, Debug, Default)]
pub struct Options {
    map: HashMap<String, String>,
}

impl Options {
    pub fn parse(text: &str) -> Self {
        let map = text
            .split(';')
            .filter_map(|p| p.split_once('='))
            .map(|(k, v)| (k.to_string(), v.to_string()))
            .collect();
        Self { map }
    }

    pub fn set(&mut self, key: &str, value: &str) {
        self.map.insert(key.into(), value.into());
    }

    pub fn text(&self, key: &str) -> &str {
        self.map.get(key).map(String::as_str).unwrap_or("")
    }

    pub fn num(&self, key: &str) -> f64 {
        self.text(key).parse().ok().filter(|v: &f64| v.is_finite()).unwrap_or(0.0)
    }

    pub fn int(&self, key: &str) -> u32 {
        self.num(key).max(0.0) as u32
    }

    pub fn flag(&self, key: &str) -> bool {
        self.text(key) == "1"
    }

    pub fn quality(&self) -> u8 {
        match self.int("q") {
            0 => 70,
            q => q.min(100) as u8,
        }
    }

    pub fn resize(&self) -> Resize {
        Resize {
            kind: [Kind::Original, Kind::Box, Kind::Percent][(self.int("kind") as usize).min(2)],
            width: self.int("w"),
            height: self.int("h"),
            percent: self.int("pct"),
            fit: [Fit::Inside, Fit::Crop, Fit::Stretch][(self.int("fit") as usize).min(2)],
            upscale: self.flag("up"),
            follow_orientation: self.flag("orient"),
            min_side: self.int("min"),
        }
    }
}
