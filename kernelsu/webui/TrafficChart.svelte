<script>
  import Activity from "@lucide/svelte/icons/activity";
  import * as Card from "$lib/components/ui/card/index.js";
  import { bytes, windowMs } from "./traffic.js";

  const id = $props.id();
  const series = [
    { key: "down", label: "下载", color: "text-download" },
    { key: "up", label: "上传", color: "text-upload" },
  ];
  let { samples } = $props();
  let latest = $derived(samples[samples.length - 1]);
  let peak = $derived(Math.max(1, ...samples.map(p => Math.max(p.up, p.down))));

  function x(point) {
    return 600 * (1 - (latest.time - point.time) / windowMs);
  }

  function line(key) {
    return samples.map(p => x(p) + "," + (116 - 112 * p[key] / peak)).join(" ");
  }
</script>

<Card.Root>
  <Card.Header>
    <div class="panel-heading">
      <h2><Activity size={18} />流量趋势</h2>
      <span class="hint">最近 {windowMs / 1000} 秒</span>
    </div>
  </Card.Header>
  <Card.Content class="flex flex-1 flex-col">
    <dl class="mb-4 grid grid-cols-2 gap-4">
      {#each series as { key, label, color }}
        <div>
          <dt class="hint flex items-center gap-1.5">
            <span class={"size-2 rounded-full bg-current " + color}></span>{label}
          </dt>
          <dd class="mt-1 text-lg font-semibold">{latest ? bytes(latest[key]) + "/s" : "—"}</dd>
        </div>
      {/each}
    </dl>
    {#if samples.length >= 2}
      <span class="hint">{bytes(peak)}/s</span>
      <svg class="min-h-32 w-full flex-1" viewBox="0 0 600 120" preserveAspectRatio="none"
        role="img" aria-label="最近 60 秒的上传和下载速率曲线">
        <path d="M0 4H600 M0 60H600 M0 116H600" class="stroke-border" stroke-dasharray="4 4" />
        {#each series as { key, color }}
          {@const points = line(key)}
          <g class={color}>
            <linearGradient id={id + key} x1="0" y1="0" x2="0" y2="1">
              <stop stop-color="currentColor" stop-opacity=".22" />
              <stop offset="1" stop-color="currentColor" stop-opacity=".02" />
            </linearGradient>
            <polygon points={points + " 600,116 " + x(samples[0]) + ",116"} fill={"url(#" + id + key + ")"} />
            <polyline {points} fill="none" stroke="currentColor" stroke-width="2"
              stroke-dasharray={key === "up" ? "5 3" : undefined}
              stroke-linejoin="round" vector-effect="non-scaling-stroke" />
          </g>
        {/each}
      </svg>
      <div class="hint flex justify-between"><span>{windowMs / 1000} 秒前</span><span>现在</span></div>
    {:else}
      <p class="hint grid min-h-42 flex-1 place-items-center rounded-lg border border-dashed">等待更多流量样本</p>
    {/if}
  </Card.Content>
</Card.Root>
