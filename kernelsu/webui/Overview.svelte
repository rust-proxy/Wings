<script>
  import ArrowDown from "@lucide/svelte/icons/arrow-down";
  import ArrowUp from "@lucide/svelte/icons/arrow-up";
  import Cable from "@lucide/svelte/icons/cable";
  import MemoryStick from "@lucide/svelte/icons/memory-stick";
  import Network from "@lucide/svelte/icons/network";
  import { Badge } from "$lib/components/ui/badge/index.js";
  import * as Card from "$lib/components/ui/card/index.js";
  import ProcessStatus from "./ProcessStatus.svelte";
  import ReadError from "./ReadError.svelte";
  import TrafficChart from "./TrafficChart.svelte";
  import { bytes } from "./traffic.js";

  let { core, samples } = $props();
  let stats = $derived(core.stats);

  function target({ host, destinationIP, destinationPort }) {
    const name = host || destinationIP;
    if (!name) return "未知目标";
    return (name.includes(":") ? "[" + name + "]" : name) + ":" + destinationPort;
  }
</script>

{#snippet metric(Icon, label, value, color)}
  <div>
    <dt class="hint flex items-center gap-1.5"><Icon class={color} size={15} />{label}</dt>
    <dd class="mt-1 text-xl font-semibold tracking-tight">{value}</dd>
  </div>
{/snippet}

<section aria-label={"内核 PID " + core.pid} class="grid min-w-0 gap-4 md:grid-cols-2">
  <Card.Root class="md:col-span-2">
    <Card.Header class={stats ? "border-b" : ""}>
      <ProcessStatus {core} />
    </Card.Header>
    <Card.Content>
      {#if stats}
        <dl class="grid grid-cols-2 gap-4 sm:grid-cols-4">
          {@render metric(ArrowDown, "累计下载", bytes(stats.downloadTotal), "text-download")}
          {@render metric(ArrowUp, "累计上传", bytes(stats.uploadTotal), "text-upload")}
          {@render metric(Cable, "活跃连接", stats.connectionCount)}
          {@render metric(MemoryStick, "内存占用", bytes(stats.memory))}
        </dl>
      {:else}
        <ReadError title="无法读取连接统计" message={core.error} />
      {/if}
    </Card.Content>
  </Card.Root>

  {#if stats}
    <TrafficChart {samples} />

    <Card.Root>
      <Card.Header>
        <div class="panel-heading">
          <h2><Network size={18} />活跃连接</h2>
          <span class="hint">按收发总量 · 前 5 条</span>
        </div>
      </Card.Header>
      <Card.Content>
        <ul class="divide-y">
          {#each stats.connections as connection}
            <li class="grid grid-cols-[1fr_auto] items-center gap-x-3 gap-y-1 py-3 first:pt-0 last:pb-0">
              <span class="font-medium">{target(connection.metadata)}</span>
              <span class="text-sm font-medium">{bytes(connection.download + connection.upload)}</span>
              <div class="hint col-span-2 flex items-start gap-2">
                <Badge variant="secondary" class="rounded-md px-1.5 font-mono text-[11px]">
                  {connection.metadata.network.toUpperCase()}
                </Badge>
                <span>{connection.rule || "未提供规则"}{connection.chains.length ? " · " + connection.chains.join(" → ") : ""}</span>
              </div>
            </li>
          {:else}
            <li class="hint py-6 text-center">采样时没有活跃连接</li>
          {/each}
        </ul>
      </Card.Content>
    </Card.Root>
  {/if}
</section>
