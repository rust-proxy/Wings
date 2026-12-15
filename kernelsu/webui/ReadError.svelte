<script>
  import TriangleAlert from "@lucide/svelte/icons/triangle-alert";
  import * as Alert from "$lib/components/ui/alert/index.js";
  let { title, message } = $props();
</script>

<Alert.Root variant="destructive" class="p-3">
  <TriangleAlert />
  <Alert.Title>{title}</Alert.Title>
  <Alert.Description class="whitespace-pre-wrap">{message}</Alert.Description>
</Alert.Root>
