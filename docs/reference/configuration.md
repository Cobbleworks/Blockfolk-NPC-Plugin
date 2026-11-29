# config.yml

Global settings are created at `plugins/Blockfolk/config.yml`. Restart the server after changing provider settings.

## General settings

| Key | Default | Description |
| --- | ---: | --- |
| `chat-input-timeout-seconds` | `60` | Time allowed to answer a Blockfolk admin chat prompt. |
| `question-timeout-seconds` | `30` | Time allowed to answer an NPC question before its cancel/timeout branch runs. |
| `proximity-transition-cooldown-seconds` | `3` | Debounces rapid approach/leave transitions while an NPC starts or stops moving. |
| `mineskin-api-key` | empty | Optional key for higher MineSkin limits when resolving external skin image URLs. |
| `health-bars.enabled` | `true` | Shows a small health bar above damaged NPCs until they are back to full health. |
| `health-bars.view-distance` | `16` | Blocks within which players see the health bar. |
| `health-regeneration.enabled` | `true` | Damaged NPCs heal back to full on their own once out of combat. |
| `health-regeneration.delay-seconds` | `10` | Seconds without fighting or taking damage before an NPC starts to heal. |
| `health-regeneration.seconds-to-full` | `40` | Seconds an NPC needs to heal completely. Healing scales with max HP, so this is the same for every NPC. |
| `scenes.notify-skipped` | `true` | Online administrators get a short chat message when a trigger could not start a scene, for example because an NPC is busy in another scene. |
| `scenes.return-teleport-distance` | `48` | After a scene, NPCs of roles without wrap-up actions go back to where the scene found them. Farther away than this many blocks, or in another world, they are teleported instead of walking. |

## OpenRouter settings

| Key | Default | Description |
| --- | --- | --- |
| `openrouter.endpoint` | `https://openrouter.ai/api/v1/chat/completions` | Chat-completions endpoint. HTTPS is required. |
| `openrouter.api-key` | empty | OpenRouter API key. Leave empty to keep AI unavailable. |
| `openrouter.model` | `deepseek/deepseek-v4-flash-0731` | OpenRouter model identifier. |
| `openrouter.timeout-seconds` | `17` | Network request timeout. Increase it for slower providers. |
| `openrouter.max-tokens` | `1600` | Maximum output allowance per request, including any reasoning tokens. |
| `openrouter.reasoning-effort` | `low` | How much the model may think before acting: `none`, `minimal`, `low`, `medium`, or `high`. Change it in-game with `/bf config ai reasoning`. Some reasoning makes NPCs follow through on requested actions more reliably; `none` gives the lowest latency. Models without reasoning support ignore it. |

Gameplay requests use native function calls with temperature `0.3`; memory review requests JSON output.

## AI control

| Key | Default | Description |
| --- | ---: | --- |
| `ai-control.invocation-cooldown-seconds` | `2` | Per-NPC protection in addition to event-specific trigger throttling. |
| `ai-control.conversation-history-limit` | `20` | Recent conversation lines retained per NPC conversation. `0` disables history. |
| `ai-control.npc-conversations.max-replies` | `6` | Response rounds one conversation between NPCs may trigger. `0` turns NPC replies off. |
| `ai-control.npc-conversations.max-duration-seconds` | `120` | Hard time limit for one conversation between NPCs. |
| `ai-control.npc-conversations.cooldown-seconds` | `120` | Wait before the same NPCs talk again, and before **On Nearby NPC** fires again for the same pair. |
| `ai-control.npc-conversations.reply-delay-seconds` | `2` | Pause after a line before listening NPCs respond. |
| `ai-control.npc-conversations.hearing-range` | `12` | Blocks within which NPCs hear another NPC speak. |
| `ai-control.npc-conversations.player-range` | `32` | Conversations between NPCs and **On Nearby NPC** only run with a player this close. |

NPC-specific context, memory, inventory access, chat and NPC responses, and allowed actions are configured through each preset's [AI Behaviour menu](/features/ai-behaviour), not in this file.

## Complete default file

```yaml
chat-input-timeout-seconds: 60
question-timeout-seconds: 30
proximity-transition-cooldown-seconds: 3
mineskin-api-key: ""
health-bars:
  enabled: true
  view-distance: 16

health-regeneration:
  enabled: true
  delay-seconds: 10
  seconds-to-full: 40

openrouter:
  endpoint: "https://openrouter.ai/api/v1/chat/completions"
  api-key: ""
  model: "deepseek/deepseek-v4-flash-0731"
  timeout-seconds: 17
  max-tokens: 1600
  reasoning-effort: "low"

ai-control:
  invocation-cooldown-seconds: 2
  conversation-history-limit: 20
  npc-conversations:
    max-replies: 6
    max-duration-seconds: 120
    cooldown-seconds: 120
    reply-delay-seconds: 2
    hearing-range: 12
    player-range: 32
```
