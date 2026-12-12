use tokio::io::{AsyncBufReadExt, AsyncRead, AsyncWrite, AsyncWriteExt, BufReader};
use tokio::net::TcpListener;
use wings_controller::ClashController;

async fn reply(stream: impl AsyncRead + AsyncWrite + Unpin, status: &str, body: &[u8]) -> String {
    let mut stream = BufReader::new(stream);
    let mut headers = String::new();
    while !headers.ends_with("\r\n\r\n") {
        assert_ne!(stream.read_line(&mut headers).await.unwrap(), 0);
    }
    stream
        .write_all(
            format!(
                "HTTP/1.1 {status}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                body.len()
            )
            .as_bytes(),
        )
        .await
        .unwrap();
    stream.write_all(body).await.unwrap();
    headers
}

#[tokio::test]
async fn loopback_authenticates_and_surfaces_denial_and_delay() {
    let listener = TcpListener::bind(("127.0.0.1", 0)).await.unwrap();
    let controller =
        ClashController::loopback(listener.local_addr().unwrap().port(), "test-token".into());
    let server = async {
        for (prefix, status, body) in [
            ("GET /version ", "401 Unauthorized", ""),
            (
                "GET /proxies/A%2FB/delay?url=http%3A%2F%2F127.0.0.1%2F&timeout=300 ",
                "200 OK",
                r#"{"delay":8}"#,
            ),
        ] {
            let (stream, _) = listener.accept().await.unwrap();
            let headers = reply(stream, status, body.as_bytes()).await;
            assert!(headers.starts_with(prefix));
            assert!(
                headers
                    .to_ascii_lowercase()
                    .contains("\r\nauthorization: bearer test-token\r\n")
            );
        }
    };
    let calls = async {
        assert!(
            controller
                .check_ready()
                .await
                .unwrap_err()
                .to_string()
                .contains("401 Unauthorized")
        );
        let measured = controller
            .get_proxy_delay("A/B".into(), Some("http://127.0.0.1/".into()), Some(300))
            .await
            .unwrap();
        assert_eq!(measured.delay, 8);
    };
    tokio::join!(server, calls);
}

#[cfg(windows)]
#[tokio::test]
async fn tun_worker_uses_the_selected_windows_named_pipe() {
    use tokio::net::windows::named_pipe::ServerOptions;
    use wings_controller::{HttpController, Operation};

    let endpoint = format!(r"\\.\pipe\wings-controller-test-{}", std::process::id());
    let pipe = ServerOptions::new()
        .first_pipe_instance(true)
        .create(&endpoint)
        .unwrap();
    let http = HttpController::worker(endpoint);
    let server = async {
        pipe.connect().await.unwrap();
        let request = reply(pipe, "200 OK", b"{}").await;
        assert!(request.starts_with("GET /version HTTP/1.1\r\n"));
    };
    let (_, result) = tokio::join!(server, http.execute(Operation::Version));
    assert_eq!(&result.unwrap()[..], b"{}");
}
