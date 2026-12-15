<script>
  import { Badge } from "$lib/components/ui/badge/index.js";
  let { core } = $props();
</script>

<div class="panel-heading">
  {#if core}
    <Badge class="h-6 gap-1.5 bg-emerald-500/10 px-2.5 text-emerald-700 dark:text-emerald-400">
      <span class="size-1.5 rounded-full bg-emerald-500"></span>
      运行中
    </Badge>
    <span class="hint font-mono">PID {core.pid} · UID {core.uid}</span>
  {:else}
    <Badge variant="secondary">未运行</Badge>
  {/if}
</div>
