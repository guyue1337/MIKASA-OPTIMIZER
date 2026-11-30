pub use mikasa_core::speedtest::*;

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::net::TcpListener;

    #[tokio::test]
    async fn tcp_latency_probe_reaches_a_local_listener() {
        let listener = TcpListener::bind(("127.0.0.1", 0))
            .await
            .expect("bind local listener");
        let address = listener.local_addr().expect("read local listener address");
        let server = tokio::spawn(async move {
            loop {
                if listener.accept().await.is_err() {
                    break;
                }
            }
        });

        let probe = tcp_latency_probe(address.ip(), address.port(), 4, 1000).await;
        server.abort();

        assert!(probe.ok, "local probe should succeed: {}", probe.last_error);
        assert_eq!(probe.success, 4);
        assert_eq!(probe.loss_pct, 0.0);
        assert!(probe.avg_ms >= 0.0);
    }

    #[test]
    fn parse_ip_accepts_valid_and_rejects_invalid_values() {
        assert_eq!(parse_ip("1.1.1.1").unwrap().to_string(), "1.1.1.1");
        assert_eq!(
            parse_ip("2606:4700:4700::1111").unwrap().to_string(),
            "2606:4700:4700::1111"
        );
        assert!(parse_ip("not-an-ip").is_err());
    }
}
