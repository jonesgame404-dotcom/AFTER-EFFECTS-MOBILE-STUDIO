/**
 * Shared styles for the new phone screens (phone control, reminders, privacy, diagnostics,
 * memory): used both in Settings pages and in the bottom-sheet dashboard tab.
 */
export const AIR_CSS = `
/* Phone control / reminders / privacy / diagnostics (MY PERSONAL AI ASSISTANT) */
.air-card{padding:16px 18px;display:flex;flex-direction:column;gap:12px}
.ps-card.air-card{border:1px solid var(--edge);border-radius:24px;background:#1d0b0b}
/* In the bottom sheet (not inside Settings): its own card look. */
.ph-sheet .air-card{border:1px solid var(--edge);border-radius:20px;background:rgba(255,255,255,.05)}
.air-card h4{margin:0;font:500 17px/1.3 "Geist Variable",sans-serif;color:var(--text)}
.air-card label{display:flex;flex-direction:column;gap:6px;font-size:15px;color:var(--muted)}
.air-card input,.air-card select{font-size:16px}
.air-card .jv-hint{margin:0}
.air-card .jv-reset{flex:none}
.air-card>*+*{border-top:0}
.air-card h4{margin:0;font:500 17px/1.3 "Geist Variable",sans-serif;color:var(--text)}
.air-grid{display:grid;grid-template-columns:auto 1fr;gap:8px 16px;align-items:baseline;font-size:15px}
.air-grid>span:nth-child(odd){color:var(--muted)}
.air-grid>b{font-weight:500;text-align:right;color:var(--text)}
.air-btns{display:flex;flex-wrap:wrap;gap:8px}
.air-btns button{flex:0 1 auto;min-height:44px;padding:10px 16px;border:1px solid var(--edge);border-radius:999px;background:rgba(255,255,255,.04);color:var(--text);font:500 14px/1.2 "Geist Variable",sans-serif;cursor:pointer}
.air-btns button.on{background:var(--acc);border-color:var(--acc);color:#0a0303}
.air-btns button:active{opacity:.7}
.air-apps{display:flex;flex-wrap:wrap;gap:6px;max-height:38dvh;overflow-y:auto}
.air-apps button{padding:8px 12px;border:1px solid var(--edge);border-radius:999px;background:none;color:var(--text);font-size:14px;cursor:pointer}
.air-rem{display:flex;flex-direction:column;gap:8px;padding:10px 0}
.air-rem+.air-rem{border-top:1px solid var(--edge)}
.air-rem.off b,.air-rem.off small{opacity:.55}
.air-rem b{display:block;font-size:16px;font-weight:500}
.air-rem small{display:block;margin-top:2px;font-size:13px;color:var(--muted)}
.air-perm{display:flex;align-items:center;gap:14px;padding:8px 0}
.air-perm+.air-perm{border-top:1px solid var(--edge)}
.air-perm span:first-child{flex:1;min-width:0}
.air-perm b{display:block;font-size:16px;font-weight:500}
.air-perm small{display:block;margin-top:2px;font-size:13px;color:var(--muted)}
.air-on{flex:none;padding:4px 12px;border-radius:999px;background:rgba(75,224,138,.16);color:#4be08a;font-size:13px;font-weight:600}
.air-off{flex:none;padding:4px 12px;border-radius:999px;background:rgba(255,255,255,.08);color:var(--muted);font-size:13px;font-weight:600}
.air-big{font:500 30px/1 "Geist Variable",sans-serif;letter-spacing:-.02em;color:var(--text)}
.air-checks{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:8px;font-size:15px}
.air-checks li.ok{color:#4be08a}
.air-checks li.bad{color:var(--muted)}
.air-facts{display:flex;flex-direction:column}
.air-file{display:inline-flex;align-items:baseline;gap:6px;padding:8px 12px;border:1px solid var(--edge);border-radius:999px;font-size:14px}
.air-file small{color:var(--muted);font-size:12px}
`;
