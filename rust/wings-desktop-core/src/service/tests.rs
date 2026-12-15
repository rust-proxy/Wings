use super::*;
use tokio::io::duplex;

async fn call(service: &Service, msg: Value) -> Value {
    let (mut client, server) = duplex(4096);
    client
        .write_all(format!("{msg}\n").as_bytes())
        .await
        .unwrap();
    service.handle(server).await.unwrap();
    serde_json::from_slice(&frame(client).await.unwrap()).unwrap()
}

fn fixture() -> (tempfile::TempDir, Service, Arc<Control>, String) {
    // Like the worker, this child exits when the service closes its stdin.
    #[cfg(windows)]
    let mut cmd = {
        let mut cmd = Command::new("cmd.exe");
        cmd.args(["/d", "/c", "set /p waiting="]);
        cmd
    };
    #[cfg(unix)]
    let mut cmd = Command::new("cat");
    let child = cmd
        .stdin(Stdio::piped())
        .kill_on_drop(true)
        .spawn()
        .unwrap();
    let id = uuid::Uuid::new_v4().to_string();
    #[cfg(unix)]
    let work = tempfile::tempdir_in("/tmp").unwrap();
    #[cfg(windows)]
    let work = tempfile::tempdir().unwrap();
    let endpoint = tunnel::endpoint(work.path(), &id);
    let control = Arc::new(Control::new(id, HttpController::worker(endpoint.clone())));
    let session = Session {
        child,
        name: "test".into(),
        control: control.clone(),
    };
    let service = Service {
        work: work.path().to_owned(),
        host: Host {
            session: Some(session),
            failure: None,
        }
        .into(),
    };
    (work, service, control, endpoint)
}

#[tokio::test]
async fn status_and_stop_preempt_a_stalled_delay() {
    let (_work, service, session, endpoint) = fixture();
    let id = session.id.as_str();
    #[cfg(windows)]
    let listener = tokio::net::windows::named_pipe::ServerOptions::new()
        .first_pipe_instance(true)
        .create(&endpoint)
        .unwrap();
    #[cfg(unix)]
    let listener = tokio::net::UnixListener::bind(&endpoint).unwrap();
    let delay = call(&service, json!({"op":"delay","id":id,"name":"A"}));
    let control = async {
        #[cfg(windows)]
        let mut stream = {
            listener.connect().await.unwrap();
            listener
        };
        #[cfg(unix)]
        let (mut stream, _) = listener.accept().await.unwrap();
        let line = frame(&mut stream).await.unwrap();
        assert!(line.starts_with(b"GET /proxies/A/delay?"));
        // Do not reply. Status and stop must complete before the worker's HTTP timeout.
        assert_eq!(session.delays.available_permits(), MAX_DELAYS - 1);
        assert_eq!(session.queries.available_permits(), MAX_QUERIES);
        let _full = session
            .pending
            .try_acquire_many(session.pending.available_permits() as u32)
            .unwrap();
        let busy = call(&service, json!({"op":"mode","id":id})).await;
        assert!(
            busy["error"]
                .as_str()
                .unwrap()
                .starts_with("TUN service busy")
        );
        assert_eq!(
            call(&service, json!({"op":"stop","id":"old"})).await["error"],
            "Stale TUN session"
        );
        assert!(!session.closed.is_cancelled());
        assert_eq!(call(&service, json!({"op":"status"})).await["ok"]["id"], id);
        assert_eq!(
            call(&service, json!({"op":"stop","id":id})).await,
            json!({"ok":null})
        );
    };
    let (result, _) = timeout(Duration::from_secs(3), async {
        tokio::join!(delay, control)
    })
    .await
    .expect("control requests blocked behind delay");
    assert_eq!(result["error"], "TUN session stopped");
}

#[tokio::test]
async fn worker_exit_cancels_queued_requests_across_all_limits() {
    let (_work, service, session, _) = fixture();
    let id = &session.id;
    let _delays = session.delays.try_acquire_many(MAX_DELAYS as u32).unwrap();
    let _queries = session
        .queries
        .try_acquire_many(MAX_QUERIES as u32)
        .unwrap();
    let _selection = session.selections.try_acquire().unwrap();
    let capacity = session.pending.available_permits();
    let exit = async {
        // The three operations have reached their limits without holding the host lock.
        assert_eq!(session.pending.available_permits(), capacity - 3);
        let mut host = service.host.lock().await;
        host.session.as_mut().unwrap().child.kill().await.unwrap();
        host.reap(&service.work).unwrap();
        assert!(host.session.is_none());
    };
    let (delay, query, selection, _) = timeout(Duration::from_secs(3), async {
        tokio::join!(biased;
            call(&service, json!({"op":"delay","id":id,"name":"A"})),
            call(&service, json!({"op":"mode","id":id})),
            call(&service, json!({"op":"select","id":id,"group":"G","name":"A"})),
            exit
        )
    })
    .await
    .unwrap();
    for reply in [delay, query, selection] {
        assert_eq!(reply["error"], "TUN session stopped");
    }
    assert_eq!(session.pending.available_permits(), capacity);
}
