// Properties for the Kokok web page (site/index.html).
//
// Each one comes from something the page promises, and would be a bug if it were
// ever false: what it saves is what it shows, the empty notice means an empty
// list, every alarm carries its own delete button, the arm button and the status
// line agree, and a ringing alarm always has a label.
import { always, extract } from "@antithesishq/bombadil";

export * from "@antithesishq/bombadil/browser/defaults";

const STORAGE_KEY = "kokok-web-v1";

// The alarms the page saved, read the way the page reads them back.
const stored = extract((state) => {
  try {
    const raw = state.window.localStorage.getItem(STORAGE_KEY);
    const list = raw ? JSON.parse(raw) : [];
    if (!Array.isArray(list)) return [];
    return list
      .filter((a) => a && typeof a.id === "string" && typeof a.label === "string")
      .map((a) => ({ id: a.id as string, label: a.label as string }));
  } catch {
    return [];
  }
});

// The rows the table renders: one per alarm.
const rows = extract((state) =>
  Array.from(state.document.querySelectorAll("#rows tr")).map((tr) => ({
    label: tr.querySelector("b")?.textContent ?? "",
    deleteId:
      (tr.querySelector("button[data-id]") as HTMLElement | null)?.dataset.id ??
      null,
  })),
);

const emptyNoticeShown = extract((state) => {
  const el = state.document.getElementById("empty");
  return el === null
    ? null
    : state.window.getComputedStyle(el).display !== "none";
});

const timezoneNote = extract(
  (state) => state.document.getElementById("tz")?.textContent ?? "",
);

const armButton = extract(
  (state) => state.document.getElementById("arm")?.textContent ?? "",
);

const armStatus = extract(
  (state) => state.document.getElementById("st")?.textContent ?? "",
);

const ringCard = extract((state) => {
  const card = state.document.getElementById("ring");
  const label = state.document.getElementById("rl");
  if (card === null || label === null) return null;
  return {
    shown: state.window.getComputedStyle(card).display !== "none",
    label: label.textContent ?? "",
  };
});

// "Alarms stay in this browser only (localStorage)": the list on screen is
// exactly the list the page saved, no phantom row and no alarm shown twice.
export const list_shows_every_saved_alarm = always(
  () => rows.current.length === stored.current.length,
);

export const rows_show_the_saved_labels = always(() => {
  const shown = rows.current
    .map((r) => r.label)
    .sort()
    .join("\u0000");
  const saved = stored.current
    .map((a) => a.label || "Alarm")
    .sort()
    .join("\u0000");
  return shown === saved;
});

// "No alarms yet." is on screen exactly when the list is empty.
export const empty_notice_matches_the_list = always(
  () => emptyNoticeShown.current === (rows.current.length === 0),
);

// Deleting one alarm deletes one alarm: every row has its own delete button and
// no two rows share one.
export const every_alarm_has_its_own_delete = always(() => {
  const ids = rows.current.map((r) => r.deleteId);
  return (
    ids.every((id) => typeof id === "string" && id !== "") &&
    new Set(ids).size === ids.length
  );
});

// "Times use this device's time zone": the note names one, and never goes blank.
export const timezone_note_names_a_zone = always(() =>
  /time zone: \S/.test(timezoneNote.current),
);

// Arming and disarming say the same thing in the button and in the status line.
export const arm_button_and_status_agree = always(() => {
  const armed = armButton.current.trim() === "Disarm";
  return armed === armStatus.current.trim().startsWith("Armed");
});

// A ringing alarm always says which alarm it is.
export const a_ringing_alarm_shows_its_label = always(() => {
  const ring = ringCard.current;
  return ring === null || !ring.shown || ring.label.trim() !== "";
});
