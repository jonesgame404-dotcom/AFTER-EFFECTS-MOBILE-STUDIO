"""Built-in offline engine — a rule-based assistant that needs no model.

Implements the same streaming interface as OpenJarvis inference engines
(``async def stream(messages, *, model, temperature, max_tokens)``) so the
rest of the app is engine-agnostic. It handles the everyday cases (time,
math, memory, skills, identity, setup help) with deterministic logic, which
makes the app fully functional out of the box — no Ollama, no API keys.
"""

from __future__ import annotations

import asyncio
import datetime as _dt
import re
from typing import TYPE_CHECKING, Any, AsyncIterator, List, Optional

if TYPE_CHECKING:  # pragma: no cover
    from app.state import AppState


def _now_tz(tz_name: str = "") -> _dt.datetime:
    if tz_name:
        try:
            from zoneinfo import ZoneInfo

            return _dt.datetime.now(ZoneInfo(tz_name))
        except Exception:
            pass
    return _dt.datetime.now()


def _safe_eval_math(expr: str) -> Optional[float]:
    """Evaluate a pure arithmetic expression safely (no names, no calls)."""
    expr = expr.strip().rstrip("?").strip()
    if not expr or len(expr) > 120:
        return None
    if not re.fullmatch(r"[0-9+\-*/().%\s**]+", expr):
        return None
    try:
        value = eval(  # noqa: S307 — whitelist above makes this safe
            expr,
            {"__builtins__": {}},
            {},
        )
    except Exception:
        return None
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    return value


def _fmt_num(v: float) -> str:
    if isinstance(v, int) or float(v).is_integer():
        return str(int(v))
    return f"{v:.10g}"


class OfflineEngine:
    """Deterministic local assistant with the OpenJarvis engine interface."""

    engine_id = "offline"

    def __init__(self, state: Optional["AppState"] = None) -> None:
        self._state = state

    # -- engine interface -------------------------------------------------

    def health(self) -> bool:
        return True

    def list_models(self) -> List[str]:
        return ["personal-ai-offline"]

    def can_serve(self, model: str) -> bool:
        return True

    def close(self) -> None:
        return None

    async def stream(
        self,
        messages: Any,
        *,
        model: str = "personal-ai-offline",
        temperature: float = 0.7,
        max_tokens: int = 1024,
        **kwargs: Any,
    ) -> AsyncIterator[str]:
        text = self._respond(messages, kwargs.get("timezone", ""))
        # Stream word-by-word so the UI shows natural progressive output.
        parts = re.split(r"(\s+)", text)
        buf = ""
        for part in parts:
            buf += part
            if len(buf) >= 4 or part.isspace():
                yield buf
                buf = ""
                await asyncio.sleep(0.012)
        if buf:
            yield buf

    # -- intent handling ---------------------------------------------------

    def _respond(self, messages: Any, timezone: str) -> str:
        user_text = ""
        for m in reversed(list(messages)):
            role = getattr(m, "role", None)
            role = getattr(role, "value", role)
            if role == "user":
                user_text = (getattr(m, "content", "") or "").strip()
                break
        q = user_text.strip()
        low = q.lower()

        # 1. Explicit memory capture: "remember that …"
        m = re.match(
            r"^(?:please\s+)?remember\s+(?:that\s+|this\s*:\s*)?(.+)$",
            q,
            re.IGNORECASE | re.DOTALL,
        )
        if m and self._state is not None:
            fact = m.group(1).strip().rstrip(".")
            if fact:
                added = self._state.facts.add(fact, source="chat", trust="trusted")
                if added:
                    return (
                        f"Got it — I'll remember that.\n\n"
                        f"> {fact}\n\n"
                        f"It's stored in your local memory "
                        f"({self._state.facts.count()} facts total) and will "
                        f"be part of my context in future conversations. "
                        f"You can review or delete it any time from the "
                        f"**Memory** panel."
                    )
                return f"I already had that one memorized:\n\n> {fact}"

        # 2. What do you remember?
        if re.search(r"\b(what|which).{0,30}\bremember\b|\bmy memor|\bwho am i\b", low):
            if self._state is None:
                return "Memory isn't available right now."
            facts = [f.text for f in self._state.facts.list()]
            if not facts:
                return (
                    "I don't have any memories about you yet. Try:\n\n"
                    "- *Remember that I prefer concise answers*\n"
                    "- *Remember that I'm working on a side project*\n\n"
                    "Everything is stored locally on this device."
                )
            lines = "\n".join(f"- {t}" for t in facts)
            return (
                f"Here's what I know about you ({len(facts)} "
                f"{'fact' if len(facts) == 1 else 'facts'}, stored locally):\n\n"
                f"{lines}"
            )

        # 3. Time & date
        if re.search(r"\b(what('?s| is)? the )?(current )?(local )?(time|date|day)\b", low) or \
           re.search(r"\bwhat time is it\b|\bwhat day is it\b|\btoday'?s date\b", low):
            now = _now_tz(timezone)
            return (
                f"It's **{now.strftime('%A, %B %d, %Y')}** "
                f"**{now.strftime('%H:%M:%S')}**"
                f"{f' ({timezone})' if timezone else ' (server local time)'}."
            )

        # 4. Math
        m = re.search(
            r"(?:compute|calculate|what(?:'s| is)|evaluate|how much is)\s+(.+?)[?]?$",
            q,
            re.IGNORECASE,
        )
        candidate = m.group(1) if m else (q if re.fullmatch(r"[\d+\-*/().%\s**]+", q) else "")
        if candidate:
            value = _safe_eval_math(candidate)
            if value is not None:
                return f"{candidate.strip().rstrip('?').strip()} = **{_fmt_num(value)}**"

        # 5. Identity / capabilities
        if re.search(r"\b(who are you|what are you|your name)\b", low):
            engine = "offline demo mode"
            if self._state is not None:
                s = self._state.settings
                engine = {
                    "ollama": f"Ollama ({s.ollama_host})",
                    "openai": f"OpenAI-compatible ({s.openai_base_url})",
                }.get(s.engine, "offline demo mode")
            return (
                "I'm **Personal AI** — your own assistant, running on this "
                "device and built on the [OpenJarvis]"
                "(https://github.com/open-jarvis/OpenJarvis) framework.\n\n"
                f"- **Current engine:** {engine}\n"
                "- **Storage:** conversations, memory, and settings all stay "
                "locally in `data/`\n"
                "- **Skills:** I can draw on the bundled OpenJarvis skill "
                "catalog (see the **Skills** panel)\n\n"
                "Ask me anything, or connect a real model in **Settings**."
            )

        if re.search(r"\b(what can you do|your capabilities|help me with|features)\b", low):
            return (
                "Here's what I can do right now:\n\n"
                "💬 **Chat** — full conversation history, streamed live\n"
                "🧠 **Remember things** — say *“remember that …”* and I'll "
                "keep it in local long-term memory\n"
                "⏰ **Time & date** — grounded in your timezone\n"
                "🧮 **Math** — *“compute 15% of 240”*\n"
                "⚡ **Skills** — 20 bundled OpenJarvis skills I can reference\n"
                "⚙️ **Connect a model** — point me at Ollama or any "
                "OpenAI-compatible endpoint in Settings\n\n"
                "I'm running in **offline demo mode** right now, so answers "
                "come from built-in logic. Connect a model for open-ended "
                "conversation."
            )

        # 6. Skills
        if re.search(r"\b(what )?skills?\b|\bshow .*skills\b", low) and self._state is not None:
            try:
                names = self._state.skills.skill_names()
            except Exception:
                names = []
            if names:
                return (
                    f"I have **{len(names)} OpenJarvis skills** available:\n\n"
                    + ", ".join(f"`{n}`" for n in names)
                    + "\n\nOpen the **Skills** panel to see what each one does. "
                    "With a connected model I can invoke them on demand."
                )

        # 7. Gratitude / bye
        if re.fullmatch(r"(thanks|thank you|ty|cheers|bye|goodbye|see you)[.!]*", low):
            return "Anytime. I'll be here — everything's saved locally. 👋"

        # 8. Attached images — offline mode has no vision, say so honestly.
        if "image(s) attached" in q:
            n = 1
            m = re.search(r"\[(\d+) image\(s\) attached\]", q)
            if m:
                n = int(m.group(1))
            return (
                f"I received your {n} "
                f"{'image' if n == 1 else 'images'}, but I'm running in "
                "**offline demo mode**, which has no vision capability — so I "
                "won't pretend to see them.\n\n"
                "To analyze photos, connect a vision-capable model in "
                "**Settings**:\n"
                "- **Ollama** with a vision model (e.g. `llava`, `qwen2.5-vl`, "
                "`gemma3`)\n"
                "- Any **OpenAI-compatible** endpoint with vision (e.g. "
                "`gpt-4o-mini`)\n\n"
                "On the Android app you can also attach photos directly from "
                "the composer (📷) or capture them with the camera."
            )

        # 9. Fallback — honest about offline mode, still helpful.
        topic = q if len(q) <= 80 else q[:77] + "…"
        return (
            f"I'm currently in **offline demo mode**, so I can't give you a "
            f"full open-ended answer about “{topic}” yet — that needs a "
            f"connected model.\n\n"
            "What I *can* do without one:\n"
            "- **Remember things:** “remember that I prefer dark mode”\n"
            "- **Recall them:** “what do you remember about me?”\n"
            "- **Time & date:** “what's the date?”\n"
            "- **Math:** “compute 42 * 17”\n"
            "- **Skills:** “what skills do you have?”\n\n"
            "To unlock real conversation, open **Settings** and connect "
            "**Ollama** (one click if it's running) or any "
            "**OpenAI-compatible** endpoint — your choice stays on this "
            "device."
        )
