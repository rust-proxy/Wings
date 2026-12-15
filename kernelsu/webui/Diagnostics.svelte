<script>
  import Cpu from "@lucide/svelte/icons/cpu";
  import FileClock from "@lucide/svelte/icons/file-clock";
  import Route from "@lucide/svelte/icons/route";
  import ShieldCheck from "@lucide/svelte/icons/shield-check";
  import * as Card from "$lib/components/ui/card/index.js";
  import ProcessStatus from "./ProcessStatus.svelte";
  import ReadError from "./ReadError.svelte";

  let { snapshot } = $props();
  let processes = $derived(snapshot.processes);
  const tcpStates = {
    "01": "已建立", "02": "SYN-SENT", "03": "SYN-RECV", "04": "FIN-WAIT-1",
    "05": "FIN-WAIT-2", "06": "TIME-WAIT", "07": "CLOSED", "08": "CLOSE-WAIT",
    "09": "LAST-ACK", "0A": "LISTEN", "0B": "CLOSING",
  };
</script>

<div class="grid gap-4">
  <Card.Root>
    <Card.Header>
      <h2><Cpu size={18} />原生内核</h2>
    </Card.Header>
    <Card.Content class="grid gap-2">
      {#each processes as core (core.pid)}
        <ProcessStatus {core} />
      {:else}
        <ProcessStatus />
      {/each}
    </Card.Content>
  </Card.Root>

  <Card.Root>
    <Card.Header>
      <h2><Route size={18} />策略路由</h2>
      <Card.Description>优先级 9055 · 路由表 17893</Card.Description>
    </Card.Header>
    <Card.Content class="grid gap-4 md:grid-cols-2">
      {#each [4, 6] as family}
        <div>
          <h3 class="mb-1.5 font-mono text-xs font-medium">IPv{family}</h3>
          <pre>{snapshot["route" + family].join("\n") || "未发现模块规则或路由"}</pre>
        </div>
      {/each}
    </Card.Content>
  </Card.Root>

  <Card.Root>
    <Card.Header>
      <h2><ShieldCheck size={18} />DoT 套接字</h2>
      <Card.Description>内核持有的出站 TCP/853 连接</Card.Description>
    </Card.Header>
    <Card.Content class="grid gap-3">
      {#if !processes.length}
        <p class="hint">内核未运行</p>
      {:else if processes.some(p => p.sockets.length)}
        <div class="overflow-x-auto">
          <table class="w-full text-left text-xs whitespace-nowrap">
            <thead class="text-muted-foreground">
              <tr><th>PID</th><th>UID</th><th>Inode</th><th>TCP 状态</th></tr>
            </thead>
            <tbody>
              {#each processes as core}
                {#each core.sockets as socket}
                  <tr class="border-t">
                    <td>{core.pid}</td><td>{socket.uid}</td><td>{socket.inode}</td>
                    <td>{tcpStates[socket.state] ?? socket.state}</td>
                  </tr>
                {/each}
              {/each}
            </tbody>
          </table>
        </div>
      {:else if !processes.some(p => p.socket_error)}
        <p class="hint">采样时没有 TCP/853 套接字</p>
      {/if}
      {#each processes as core}
        {#if core.socket_error}
          <ReadError title={"无法读取 PID " + core.pid + " 的套接字"} message={core.socket_error} />
        {/if}
      {/each}
    </Card.Content>
  </Card.Root>

  <Card.Root>
    <Card.Header>
      <h2><FileClock size={18} />最近的 DNS 超时</h2>
      <Card.Description>当前内核的系统日志，每个进程最近 20 条</Card.Description>
    </Card.Header>
    <Card.Content class="grid gap-3">
      {#if !processes.length}
        <p class="hint">内核未运行</p>
      {:else if !processes.some(p => p.log_error || p.timeouts.length)}
        <p class="hint">当前日志中未发现 DNS 超时</p>
      {/if}
      {#each processes as core}
        {#if core.log_error}
          <ReadError title={"无法读取 PID " + core.pid + " 的日志"} message={core.log_error} />
        {/if}
        {#each core.timeouts as line}
          <pre>PID {core.pid}　{line}</pre>
        {/each}
      {/each}
    </Card.Content>
  </Card.Root>
</div>

<style>
  th, td {
    padding: 0.625rem 0.75rem 0.625rem 0;
    font-weight: 500;
  }
</style>
