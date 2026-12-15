<script>
  import { onMount } from "svelte";
  import Clock3 from "@lucide/svelte/icons/clock-3";
  import LayoutDashboard from "@lucide/svelte/icons/layout-dashboard";
  import RefreshCw from "@lucide/svelte/icons/refresh-cw";
  import ScanLine from "@lucide/svelte/icons/scan-line";
  import ServerOff from "@lucide/svelte/icons/server-off";
  import Smartphone from "@lucide/svelte/icons/smartphone";
  import Wind from "@lucide/svelte/icons/wind";
  import { Badge } from "$lib/components/ui/badge/index.js";
  import { Button } from "$lib/components/ui/button/index.js";
  import * as Card from "$lib/components/ui/card/index.js";
  import { Switch } from "$lib/components/ui/switch/index.js";
  import * as Tabs from "$lib/components/ui/tabs/index.js";
  import ReadError from "./ReadError.svelte";
  import { readSnapshot } from "./snapshot.js";
  import { addSample } from "./traffic.js";
  import Diagnostics from "./Diagnostics.svelte";
  import Overview from "./Overview.svelte";

  let view = $state("overview");
  let automatic = $state(true);
  let request = $state("unmounted");
  let busy = $derived(request === "reading" || request === "queued");
  let snapshot = $state(null);
  let sampledAt = $state("");
  let failure = $state("");
  let history = $state({});
  let generation = 0;
  let timer;

  async function refresh() {
    clearTimeout(timer);
    if (request === "unmounted" || document.hidden) return;
    if (busy) {
      request = "queued";
      return;
    }
    const current = generation;
    request = "reading";
    try {
      const result = await readSnapshot(view);
      if (current !== generation) return;
      if (view === "overview") history = addSample(history, result, performance.now());
      snapshot = result;
      sampledAt = new Date().toLocaleTimeString("zh-CN", { hour12: false });
      failure = "";
    } catch (error) {
      if (current !== generation) return;
      sampledAt = "";
      failure = error.message;
      snapshot = null;
      history = {};
    } finally {
      if (request === "unmounted") return;
      const queued = request === "queued";
      request = "idle";
      if (queued) {
        refresh();
      } else if (current === generation && view === "overview" && automatic && window.ksu?.exec) {
        timer = setTimeout(refresh, snapshot?.length ? 2000 : 10000);
      }
    }
  }

  function invalidate() {
    generation++;
    clearTimeout(timer);
    if (request === "queued") request = "reading";
    history = {};
  }

  function changeView(next) {
    if (view === next) return;
    invalidate();
    view = next;
    snapshot = null;
    sampledAt = "";
    failure = "";
    refresh();
  }

  function setAutomatic(checked) {
    automatic = checked;
    if (automatic) {
      invalidate();
      refresh();
    } else {
      clearTimeout(timer);
    }
  }

  onMount(() => {
    request = "idle";
    function visibilityChanged() {
      invalidate();
      if (!document.hidden && (snapshot === null || (view === "overview" && automatic))) refresh();
    }
    document.addEventListener("visibilitychange", visibilityChanged);
    refresh();
    return () => {
      request = "unmounted";
      invalidate();
      document.removeEventListener("visibilitychange", visibilityChanged);
    };
  });
</script>

{#snippet empty(Icon, title, description)}
  <Card.Root>
    <Card.Content class="flex flex-col items-center gap-2 py-10 text-center">
      <div class="mb-2 rounded-2xl border bg-muted p-3">
        <Icon class="size-6" />
      </div>
      <h2>{title}</h2>
      <p class="max-w-xs text-sm leading-6 text-muted-foreground">{description}</p>
    </Card.Content>
  </Card.Root>
{/snippet}

{#snippet unavailable()}
  {#if busy}
    <p role="status" class="py-16 text-center text-sm text-muted-foreground">正在读取设备数据…</p>
  {:else if !window.ksu?.exec}
    {@render empty(Smartphone, "请从 KernelSU 打开", "在 KernelSU 管理器的模块列表中，打开 Wings TPROXY 的 WebUI 查看设备数据。")}
  {:else}
    <ReadError title={view === "overview" ? "无法读取内核状态" : "无法读取网络诊断"} message={failure} />
  {/if}
{/snippet}

<main class="mx-auto max-w-4xl px-4 pt-5 pb-10 sm:px-6 sm:pt-8">
  <header class="mb-5 flex items-center justify-between gap-2">
    <h1 class="flex items-center gap-2 text-xl font-bold tracking-tight">
      <span class="rounded-xl bg-primary p-2 text-primary-foreground"><Wind class="size-5" /></span>
      Wings
      <Badge variant="outline" class="rounded-md px-1.5 font-mono tracking-wide text-muted-foreground">TPROXY</Badge>
    </h1>
    <Button variant="outline" class="h-10 gap-2 px-3 shadow-xs" disabled={busy} onclick={refresh}>
      <RefreshCw class={busy ? "motion-safe:animate-spin" : ""} />
      刷新
    </Button>
  </header>

  <Tabs.Root value={view} onValueChange={changeView} class="gap-0">
    <Tabs.List aria-label="仪表盘视图" class="w-full rounded-xl p-1 group-data-horizontal/tabs:h-12">
      <Tabs.Trigger value="overview" class="rounded-lg"><LayoutDashboard />运行总览</Tabs.Trigger>
      <Tabs.Trigger value="diagnostics" class="rounded-lg"><ScanLine />网络诊断</Tabs.Trigger>
    </Tabs.List>

    <div class="panel-heading min-h-13">
      <span class="hint flex items-center gap-1.5">
        <Clock3 class="size-3.5" />
        {sampledAt ? "采样于 " + sampledAt : busy ? "正在采样" : "暂无采样"}
      </span>
      {#if view === "overview"}
        <div class="flex items-center gap-2">
          <label for="automatic" class="flex min-h-11 items-center text-xs font-medium">自动刷新</label>
          <Switch id="automatic" checked={automatic} onCheckedChange={setAutomatic} />
        </div>
      {/if}
    </div>

    <Tabs.Content value="overview">
      {#if view === "overview"}
        {#if snapshot === null}
          {@render unavailable()}
        {:else if !snapshot.length}
          {@render empty(ServerOff, "内核未运行", "在 Wings 中启动 KernelSU TPROXY 后，即可查看流量和活跃连接。")}
        {:else}
          <div class="grid gap-6">
            {#each snapshot as core (core.pid)}
              <Overview {core} samples={history[core.pid]?.points ?? []} />
            {/each}
          </div>
        {/if}
      {/if}
    </Tabs.Content>
    <Tabs.Content value="diagnostics">
      {#if view === "diagnostics"}
        {#if snapshot === null}
          {@render unavailable()}
        {:else}
          <Diagnostics {snapshot} />
        {/if}
      {/if}
    </Tabs.Content>
  </Tabs.Root>
</main>
