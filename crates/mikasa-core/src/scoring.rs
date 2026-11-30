pub const SPEED_WEIGHT: f64 = 0.60;
pub const LATENCY_WEIGHT: f64 = 0.30;
pub const LOSS_WEIGHT: f64 = 0.10;
pub const SPEED_CAP_MULTIPLIER: f64 = 3.0;

/// Move-only extraction of the Windows scanner score formula.
pub fn score_for(speed_mb_s: f64, latency_ms: f64, loss_pct: f64, speed_limit_mb_s: f64) -> f64 {
    let speed_norm = ((speed_mb_s / speed_limit_mb_s.max(0.1)).min(SPEED_CAP_MULTIPLIER)
        / SPEED_CAP_MULTIPLIER
        * 100.0)
        .max(0.0);
    let latency_norm = (100.0 - latency_ms / 4.0).clamp(0.0, 100.0);
    let loss_norm = (100.0 - loss_pct).clamp(0.0, 100.0);
    (speed_norm * SPEED_WEIGHT + latency_norm * LATENCY_WEIGHT + loss_norm * LOSS_WEIGHT)
        .clamp(0.0, 100.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn assert_close(actual: f64, expected: f64) {
        assert!(
            (actual - expected).abs() < 1e-9,
            "expected {expected}, got {actual}"
        );
    }

    #[test]
    fn score_formula_is_frozen_to_windows_golden_values() {
        assert_close(score_for(10.0, 100.0, 0.0, 1.0), 92.5);
        assert_close(score_for(0.5, 400.0, 25.0, 1.0), 17.5);
        assert_close(score_for(0.0, 400.0, 100.0, 1.0), 0.0);
    }

    #[test]
    fn score_speed_is_capped_at_three_times_the_configured_limit() {
        let at_cap = score_for(3.0, 0.0, 0.0, 1.0);
        let above_cap = score_for(30.0, 0.0, 0.0, 1.0);
        assert_close(at_cap, 100.0);
        assert_close(above_cap, 100.0);
    }
}
