import Anthropic from "@anthropic-ai/sdk";

// 오늘의 룩 사진 한 장 → 상의·하의·신발·가방·모자 색 (앱의 12색 중 하나, 안 보이면 null)
// 앱: POST /look, 몸통 = JPEG/PNG/WebP 바이트 그대로 (Content-Type: image/jpeg 등)
// 응답: {"top":"검정","bottom":"청","shoes":"흰색","bag":"갈색","bag_style":"shoulder","bag2":"흰색","bag2_style":"hand","hat":null}
// 사진은 저장하지 않음 (Claude 에 보내고 끝)

interface Env {
  ANTHROPIC_API_KEY: string;
  MODEL: string;
  LIMITER: RateLimit;
}

// 앱의 CLOTH_COLORS / ColorStripLook.SHORT_NAMES 와 같은 순서·이름. 바꾸면 양쪽 같이
const COLORS: [name: string, hex: string][] = [
  ["검정", "#1E2420"], ["흰색", "#F7F7F5"], ["회색", "#9AA39E"], ["베이지", "#C8A07A"],
  ["갈색", "#7A4E2D"], ["남색", "#24335C"], ["청", "#4A6FA5"], ["하늘", "#9DC6E8"],
  ["초록", "#3FA34D"], ["카키", "#6B6B3A"], ["빨강", "#C8403A"], ["노랑", "#F2C84B"],
];
const NAMES = COLORS.map(([n]) => n);
const PARTS = ["top", "bottom", "shoes", "bag", "hat"] as const;

const MAX_BYTES = 1_500_000; // 앱에서 긴 변 1024px 로 줄여 보내면 보통 200KB 안팎
const MEDIA_TYPES = ["image/jpeg", "image/png", "image/webp"] as const;
type MediaType = (typeof MEDIA_TYPES)[number];

// 가방 종류: 앱의 ColorStripLook.BAG_STYLES 순서 (백팩 / 숄더백 / 손가방)
const BAG_STYLES = ["backpack", "shoulder", "hand"] as const;

const color = { anyOf: [{ type: "string", enum: NAMES }, { type: "null" }] };
const style = { anyOf: [{ type: "string", enum: [...BAG_STYLES] }, { type: "null" }] };
const SCHEMA = {
  type: "object",
  properties: {
    ...Object.fromEntries(PARTS.map((p) => [p, color])),
    bag_style: style,
    bag2: color,
    bag2_style: style,
  },
  required: [...PARTS, "bag_style", "bag2", "bag2_style"],
  additionalProperties: false,
};

const PROMPT = `사진 속 사람이 입은 옷의 색을 아래 12색 중 가장 가까운 것 하나로 골라 주세요.
${COLORS.map(([n, h]) => `- ${n} (${h})`).join("\n")}

- top: 가장 바깥에 입은 상의 (패딩·코트가 있으면 그것)
- bottom: 바지나 치마
- shoes: 신발
- bag: 가방. 들거나 메고 있지 않으면 null
- bag_style: 가방을 어떻게 들었는지. 등에 메면 backpack, 어깨에 메거나 크로스로 메면 shoulder, 손에 들면 hand. 가방이 없으면 null
- bag2, bag2_style: 가방을 두 개 들었으면 두 번째 가방의 색과 드는 방식 (예: 크로스백 + 손에 든 에코백). 몸에 멘 가방을 bag, 손에 든 가방을 bag2 로. 가방이 하나뿐이면 둘 다 null
- hat: 모자. 쓰고 있지 않으면 null
사진에서 그 부위가 보이지 않으면 null. 무늬가 있으면 가장 넓은 색으로.`;

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);
    if (url.pathname !== "/look") return json({ error: "not_found" }, 404);
    if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

    const ip = req.headers.get("CF-Connecting-IP") ?? "unknown";
    if (!(await env.LIMITER.limit({ key: ip })).success) return json({ error: "too_many_requests" }, 429);

    const mediaType = (req.headers.get("Content-Type") ?? "").split(";")[0].trim() as MediaType;
    if (!MEDIA_TYPES.includes(mediaType)) return json({ error: "unsupported_media_type" }, 415);
    const declared = Number(req.headers.get("Content-Length") ?? 0);
    if (declared > MAX_BYTES) return json({ error: "too_large" }, 413);
    const bytes = new Uint8Array(await req.arrayBuffer());
    if (bytes.length === 0) return json({ error: "empty" }, 400);
    if (bytes.length > MAX_BYTES) return json({ error: "too_large" }, 413);

    const client = new Anthropic({ apiKey: env.ANTHROPIC_API_KEY });
    try {
      const res = await client.beta.messages.create({
        model: env.MODEL,
        max_tokens: 4000,
        betas: ["server-side-fallback-2026-07-01"],
        fallbacks: "default", // 안전 분류기가 거절하면 서버에서 다른 모델로 다시 시도
        output_config: { effort: "low", format: { type: "json_schema", schema: SCHEMA } },
        messages: [{
          role: "user",
          content: [
            { type: "image", source: { type: "base64", media_type: mediaType, data: toBase64(bytes) } },
            { type: "text", text: PROMPT },
          ],
        }],
      });
      if (res.stop_reason === "refusal") return json({ error: "refused" }, 422);
      if (res.stop_reason === "max_tokens") return json({ error: "incomplete" }, 502);
      const text = res.content.flatMap((b) => (b.type === "text" ? [b.text] : [])).join("");
      return json(normalize(JSON.parse(text)));
    } catch (e) {
      if (e instanceof Anthropic.RateLimitError) return json({ error: "busy" }, 503);
      if (e instanceof Anthropic.BadRequestError) return json({ error: "bad_image" }, 400);
      if (e instanceof Anthropic.APIError) {
        console.error("anthropic", e.status, e.message);
        return json({ error: "upstream" }, 502);
      }
      if (e instanceof SyntaxError) return json({ error: "bad_output" }, 502);
      throw e;
    }
  },
} satisfies ExportedHandler<Env>;

// 스키마로 막혀 있지만 앱이 믿고 쓰게 한 번 더 걸러 냄
function normalize(o: Record<string, unknown>) {
  const out: Record<string, string | null> = Object.fromEntries(
    PARTS.map((p) => [p, typeof o[p] === "string" && NAMES.includes(o[p]) ? o[p] : null]),
  );
  const styleOf = (v: unknown) => typeof v === "string" && (BAG_STYLES as readonly string[]).includes(v) ? v : null;
  out.bag_style = out.bag !== null ? styleOf(o.bag_style) : null;
  out.bag2 = typeof o.bag2 === "string" && NAMES.includes(o.bag2) ? o.bag2 : null;
  out.bag2_style = out.bag2 !== null ? styleOf(o.bag2_style) : null;
  // 첫 번째 가방 없이 두 번째만 왔으면 첫 번째로 올림
  if (out.bag === null && out.bag2 !== null) {
    out.bag = out.bag2; out.bag_style = out.bag2_style; out.bag2 = null; out.bag2_style = null;
  }
  return out;
}

function toBase64(bytes: Uint8Array) {
  let s = "";
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(s);
}

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8" },
  });
}
