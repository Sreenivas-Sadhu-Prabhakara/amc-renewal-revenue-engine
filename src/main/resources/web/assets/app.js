/* AMC Renewal Revenue Engine — the local interface.
 *
 * Every rule lives in the Java domain behind /api; this file only draws the
 * answers. All user text goes in with textContent, never as markup. */
(function () {
  "use strict";

  var meta = null;       // /api/state: params, contracts, nothingRecorded
  var view = null;       // the open contract
  var mode = "new";      // new | edit | correct | renew
  var calFrom = null;    // first day of the month on screen

  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined && text !== null) n.textContent = String(text);
    return n;
  }
  function byId(id) { return document.getElementById(id); }
  function clear(n) { while (n.firstChild) n.removeChild(n.firstChild); }
  function show(id, on) { byId(id).hidden = !on; }
  function row(cells, header) {
    var tr = el("tr");
    cells.forEach(function (c) {
      var td = el(header ? "th" : "td");
      if (c instanceof Node) td.appendChild(c);
      else if (c && c.text !== undefined) { td.textContent = c.text; if (c.cls) td.className = c.cls; }
      else td.textContent = c == null ? "" : String(c);
      tr.appendChild(td);
    });
    return tr;
  }
  function chip(text, colour) { return el("span", "chip " + (colour || ""), text); }
  function button(text, onClick) {
    var b = el("button", "", text);
    b.type = "button";
    b.addEventListener("click", onClick);
    return b;
  }
  function flash(msg, level) {
    var box = byId("flash");
    box.textContent = msg || "";
    if (level) box.setAttribute("data-level", level); else box.removeAttribute("data-level");
    box.hidden = !msg;
  }
  function api(method, path, body) {
    var opts = { method: method, headers: {} };
    if (body !== undefined) { opts.headers["Content-Type"] = "application/json"; opts.body = JSON.stringify(body); }
    return fetch(path, opts).then(function (r) {
      return r.json().then(function (j) {
        if (!r.ok) throw new Error(j && j.error ? j.error : "the tool returned " + r.status);
        return j;
      });
    });
  }
  function fail(e) { flash(e.message, "bad"); }
  function q(params) {
    return "?" + Object.keys(params).map(function (k) {
      return encodeURIComponent(k) + "=" + encodeURIComponent(params[k]);
    }).join("&");
  }
  function num(id) { return byId(id).value.trim(); }

  var COLOUR = {
    DELIVERED: "green", MISSED: "red", NOT_RECORDED: "red",
    OPEN: "amber", PENDING: "", CUT_SHORT: "amber"
  };
  function statusChip(s) { return chip(s.statusLabel, COLOUR[s.status]); }

  function expiryText(days) {
    if (days < 0) return "expired " + (-days) + " day(s) ago";
    if (days === 0) return "expires today";
    return "expires in " + days + " day(s)";
  }

  /* ---------- the roster ---------- */

  function loadState() {
    return api("GET", "/api/state").then(function (s) {
      meta = s;
      byId("data-file").textContent = s.dataFile;
      byId("value-unit").textContent = "in " + s.params.currency
        + ", held as whole " + (s.params.currency === "PHP" ? "centavos" : "paise");
      if (!byId("p-firmName").value) fillSettings();
      drawContracts();
      drawQuiet();
    }).then(loadPipeline).then(function () {
      if (!calFrom) calFrom = meta.today.slice(0, 8) + "01";
      return loadCalendar();
    });
  }

  function fillSettings() {
    byId("p-firmName").value = meta.params.firmName;
    byId("p-nudgeWindows").value = meta.params.nudgeWindows.join(", ");
    byId("p-graceDays").value = meta.params.graceDays;
    byId("p-currency").value = meta.params.currency;
  }

  function drawContracts() {
    var t = byId("contracts");
    clear(t);
    byId("roster-summary").textContent = meta.contracts.length
      ? meta.contracts.length + " contract(s) · today is " + meta.today
      : "";
    if (!meta.contracts.length) {
      t.appendChild(row(["No contracts yet. Start one — the visit schedule follows from the plan and the start date."]));
      return;
    }
    t.appendChild(row(["Customer", "Equipment", "Cover to", "Plan", "Delivered", "Short", "State", ""], true));
    meta.contracts.forEach(function (c) {
      var open = button("Open", function () { openContract(c.id); });
      var tr = row([
        c.customer,
        c.asset,
        { text: c.endOfCover + " · " + expiryText(c.daysToExpiry), cls: "mono" },
        c.cadence,
        c.delivery.delivered + " / " + c.delivery.obligation,
        c.delivery.shortfall ? chip(String(c.delivery.shortfall), "red") : chip("0", "green"),
        c.stateLabel,
        open
      ]);
      if (view && view.id === c.id) tr.className = "sel";
      t.appendChild(tr);
    });
  }

  /* A contract with nothing logged is not a contract with nothing due. */
  function drawQuiet() {
    var ul = byId("quiet-contracts");
    clear(ul);
    meta.nothingRecorded.forEach(function (c) {
      var li = el("li", "bad");
      li.appendChild(el("strong", "", "nothing recorded"));
      li.appendChild(document.createTextNode(c.customer + " · " + c.asset + " (" + c.id + ") has "
        + c.dueSoFar + " visit(s) past their due date and not one line in its register. "
        + "That is not the same as having no visits due."));
      ul.appendChild(li);
    });
  }

  /* ---------- one contract ---------- */

  function openContract(id) {
    return api("GET", "/api/contract" + q({ id: id })).then(function (v) {
      view = v;
      drawContract();
      drawContracts();
      show("contract-form-panel", false);
      byId("contract-panel").scrollIntoView({ block: "start" });
    }).catch(fail);
  }

  function refresh(v) {
    view = v;
    drawContract();
    return loadState();
  }

  function cell(k, v, sub, cls) {
    var d = el("div", "cell " + (cls || ""));
    d.appendChild(el("div", "k", k));
    d.appendChild(el("div", "v", v));
    if (sub) d.appendChild(el("div", "sub", sub));
    return d;
  }

  function drawContract() {
    show("contract-panel", true);
    var d = view.delivery;
    byId("contract-title").textContent = view.customer + " · " + (view.assetKind || "equipment")
      + (view.assetTag ? " " + view.assetTag : "");
    byId("contract-sub").textContent = view.id + " · " + (view.site || "no site address")
      + " · " + (view.phone || "no phone") + " · cover " + view.startDate + " to " + view.endOfCover
      + " · " + view.cadence + " · " + view.value.text + " · " + view.stateLabel;

    var p = byId("position");
    clear(p);
    p.appendChild(cell("Delivered", d.delivered + " of " + d.obligation,
      d.fullyDelivered ? "every promised visit is logged" : "promised at signing: " + d.promisedAtSigning,
      d.fullyDelivered ? "good" : ""));
    p.appendChild(cell("Shortfall", d.shortfall,
      d.shortfall ? "worth " + d.shortfallValue.text + " of this contract" : "nothing outstanding",
      d.shortfall ? "short" : "good"));
    p.appendChild(cell("Nothing recorded", d.notRecorded, "past the recording window", d.notRecorded ? "short" : ""));
    p.appendChild(cell("Still to come", d.pending, d.open ? d.open + " due now" : "not yet due"));
    p.appendChild(cell("Per visit", d.perVisit.text, "amount ÷ " + d.obligation + ", rounded half up"));

    drawContractNotes();
    drawSlots();
    drawLog();
    drawWindows();
    drawNudges();

    byId("proof-csv").href = "/api/proof.csv" + q({ id: view.id });
    byId("renew-hint").textContent = view.renewedBy
      ? "Replaced by " + view.renewedBy + ". Its own shortfall stays on this contract."
      : "A renewal starts its own schedule. Visits this contract did not deliver stay here, "
        + "where they are still counted and still claimable — they do not carry over.";
    byId("renew-contract").disabled = !!view.renewedBy;
    byId("close-form").hidden = !!view.renewedBy || !!view.closedOn;
    byId("x-date").value = meta ? meta.today : "";
  }

  function note(list, level, label, text) {
    var li = el("li", level);
    li.appendChild(el("strong", "", label));
    li.appendChild(document.createTextNode(text));
    list.appendChild(li);
  }

  function drawContractNotes() {
    var ul = byId("contract-notes");
    clear(ul);
    var d = view.delivery;
    if (d.reducedByPlanChange) {
      note(ul, "bad", "plan changed",
        "This contract was signed for " + d.promisedAtSigning + " visit(s); the plan on file now generates "
        + d.scheduled + ". The obligation stays at " + d.obligation
        + " — the " + d.reducedByPlanChange + " visit(s) lost to the change are counted as a shortfall.");
    } else if (view.planChangedSinceSigning) {
      note(ul, "warn", "plan changed",
        "The plan or amount on file differs from what was signed. What was signed is kept and the obligation is "
        + d.obligation + " visit(s).");
    }
    if (d.cutShort) {
      note(ul, "warn", "closed early",
        d.cutShort + " visit(s) never fell due because the contract was closed on " + view.closedOn
        + (view.closeReason ? " (" + view.closeReason + ")" : "")
        + ". They are still counted against what was promised.");
    }
    if (view.shorterThanOneInterval) {
      note(ul, "warn", "short term",
        "The term is shorter than one visit interval, so only the visit due on the start date is promised.");
    } else if (view.hasTail) {
      note(ul, "warn", "uneven plan",
        "The interval does not divide the term: there are " + view.tailDays
        + " day(s) of cover after the last promised visit. Lengthen the term or shorten the interval "
        + "if the customer expects a visit in that tail.");
    }
    if (d.notRecorded) {
      note(ul, "bad", "nothing recorded",
        d.notRecorded + " visit(s) are past their recording window with no line in the register. "
        + "Nothing recorded is not the same as nothing due: until a line is written, these count against you.");
    }
    if (view.predecessor) {
      var pr = view.predecessor;
      if (!pr.found) {
        note(ul, "bad", "renews " + pr.id, pr.headline + ". Its delivery history cannot be checked.");
      } else if (pr.shortfall) {
        note(ul, "bad", "renews " + pr.id,
          "The contract this one replaces is short: " + pr.headline + ", " + pr.shortfall
          + " visit(s) not delivered, worth " + pr.shortfallValue.text
          + ". Make them good or settle them — renewing does not clear them, and they stay on " + pr.id + ".");
      } else {
        note(ul, "", "renews " + pr.id, pr.headline + " on the contract this one replaces, in full.");
      }
    }
    note(ul, "", "last contact", view.lastContact.on
      ? view.lastContact.on + " — " + view.lastContact.what
      : "nothing recorded. A prepared nudge does not count; only a visit you logged or a nudge you marked sent.");
  }

  function drawSlots() {
    var t = byId("slots");
    clear(t);
    t.appendChild(row(["#", "Due", "Status", "Recording window to", "Visit date (asserted)", "Technician", "Log line"], true));
    view.slots.forEach(function (s) {
      var e = s.entry;
      var tr = row([
        { text: s.index, cls: "mono" },
        { text: s.dueDate, cls: "mono" },
        statusChip(s),
        { text: s.windowEnd, cls: "mono" },
        { text: e ? e.visitDate : "", cls: "mono" },
        e ? e.technician : "",
        { text: e ? "#" + e.seq : "", cls: "mono" }
      ]);
      if (s.status === "PENDING" || s.status === "CUT_SHORT") tr.className = "dim";
      t.appendChild(tr);
    });

    var sel = byId("v-slot");
    clear(sel);
    view.slots.forEach(function (s) {
      var o = el("option", "", "visit " + s.index + " — due " + s.dueDate + " — " + s.statusLabel);
      o.value = String(s.index);
      sel.appendChild(o);
    });
    var next = view.recordable.length ? view.recordable[0] : 1;
    sel.value = String(next);
    byId("v-visitDate").value = meta ? meta.today : "";
    byId("v-visitDate").max = meta ? meta.today : "";
  }

  function drawLog() {
    var t = byId("log");
    clear(t);
    if (!view.logLines.length) {
      t.appendChild(row(["Nothing recorded yet. Every promised visit above is still outstanding."]));
      return;
    }
    t.appendChild(row(["Line", "Recorded at (machine clock)", "Visit", "Outcome", "Visit date (asserted)",
      "Technician", "Note", "Correction"], true));
    view.logLines.forEach(function (e) {
      var corr = e.supersedes ? "replaces #" + e.supersedes : "";
      if (e.superseded) corr = (corr ? corr + " · " : "") + "superseded by a later line";
      var tr = row([
        { text: "#" + e.seq, cls: "mono" },
        { text: e.recordedAt, cls: "mono" },
        { text: e.slot, cls: "mono" },
        e.outcomeLabel,
        { text: e.visitDate, cls: "mono" },
        e.technician,
        e.note,
        corr
      ]);
      if (e.superseded) tr.className = "dim";
      t.appendChild(tr);
    });
  }

  /* ---------- nudges: prepared here, sent by you ---------- */

  function drawWindows() {
    var box = byId("windows");
    clear(box);
    var any = false;
    view.windows.forEach(function (w) {
      var d = el("div", "subcard");
      var head = el("div", "", w.days + " days before expiry — "
        + (w.prepared ? "a message is prepared" : w.reached ? "reached, nothing prepared" : "not reached yet"));
      d.appendChild(head);
      if (w.reached && !w.prepared && !view.renewedBy) {
        any = true;
        var r = el("div", "btnrow");
        ["WHATSAPP", "SMS"].forEach(function (ch) {
          r.appendChild(button("Prepare " + (ch === "SMS" ? "an SMS" : "a WhatsApp message"), function () {
            api("POST", "/api/nudge" + q({ id: view.id }), { window: w.days, channel: ch })
              .then(refresh).then(function () { flash("Message prepared. Nothing has been sent.", "ok"); })
              .catch(fail);
          }));
        });
        d.appendChild(r);
      }
      box.appendChild(d);
    });
    if (!any && !view.nudgeLines.length) {
      box.appendChild(el("p", "hint", "No renewal window has been reached yet, so there is nothing to prepare."));
    }
  }

  function drawNudges() {
    var box = byId("nudges");
    clear(box);
    view.nudgeLines.forEach(function (n) {
      var d = el("div", "nudgebox");
      d.appendChild(el("div", "state" + (n.sent ? " sent" : ""),
        "#" + n.seq + " · " + n.channel + " · " + n.window + "-day window · prepared " + n.preparedAt
        + " · " + n.state));
      d.appendChild(el("pre", "", n.text));
      var r = el("div", "btnrow");
      if (n.link) {
        var a = el("a", "btn primary", n.channel === "SMS" ? "Open in your messaging app" : "Open in WhatsApp");
        a.href = n.link;
        a.target = "_blank";
        a.rel = "noopener";
        r.appendChild(a);
      } else {
        r.appendChild(el("span", "hint", "No phone number on file, so there is no link to tap."));
      }
      if (!n.sent) {
        r.appendChild(button("I sent this", function () {
          api("POST", "/api/nudge/sent" + q({ id: view.id }), { seq: n.seq }).then(refresh).catch(fail);
        }));
      }
      d.appendChild(r);
      box.appendChild(d);
    });
  }

  /* ---------- the contract form, in four modes ---------- */

  var CUSTOMER_FIELDS = ["customer", "phone", "site", "assetKind", "assetTag", "notes"];
  var PLAN_FIELDS = ["signedOn", "startDate", "planLabel", "intervalMonths", "termMonths", "value"];

  function setFields(names, on) {
    names.forEach(function (n) {
      var f = byId("c-" + n);
      f.disabled = !on;
      f.closest(".field").hidden = !on;
    });
  }

  function openForm(which) {
    mode = which;
    show("contract-form-panel", true);
    var title = byId("contract-form-title");
    var hint = byId("contract-form-note");
    setFields(CUSTOMER_FIELDS, which === "new" || which === "edit");
    setFields(PLAN_FIELDS, which !== "edit");
    byId("field-signedOn").hidden = which === "correct";
    if (which === "new") {
      title.textContent = "New contract";
      hint.textContent = "The plan and start date you enter here are the signed terms. They are kept, and a later correction cannot reduce the number of visits promised.";
      CUSTOMER_FIELDS.concat(PLAN_FIELDS).forEach(function (n) {
        var f = byId("c-" + n);
        if (f.tagName === "SELECT") f.selectedIndex = n === "intervalMonths" ? 2 : 0;
        else f.value = n === "termMonths" ? "12" : "";
      });
      byId("c-startDate").value = meta.today;
      byId("c-signedOn").value = meta.today;
    } else if (which === "edit") {
      title.textContent = "Edit customer details — " + view.id;
      hint.textContent = "Contact details only. The plan, the amount and the visit register are untouched.";
      CUSTOMER_FIELDS.forEach(function (n) { byId("c-" + n).value = view[n] || ""; });
      byId("c-customer").value = view.customer;
    } else if (which === "correct") {
      title.textContent = "Correct the plan — " + view.id;
      hint.textContent = "Use this when the plan or the amount was typed in wrongly. The signed terms are kept: if the correction generates fewer visits, the difference is reported as a shortfall rather than quietly removed. A correction that would orphan a recorded visit is refused.";
      byId("c-startDate").value = view.startDate;
      byId("c-planLabel").value = view.plan.label;
      byId("c-intervalMonths").value = String(view.plan.intervalMonths);
      byId("c-termMonths").value = String(view.plan.termMonths);
      byId("c-value").value = view.value.text.replace(/[^0-9.]/g, "");
    } else {
      title.textContent = "Renew " + view.id + " — " + view.customer;
      hint.textContent = "The customer and asset come across. The renewal gets its own schedule from its own start date; whatever " + view.id + " did not deliver stays on " + view.id + ".";
      byId("c-startDate").value = view.endOfCover ? addDay(view.endOfCover) : meta.today;
      byId("c-signedOn").value = meta.today;
      byId("c-planLabel").value = view.plan.label;
      byId("c-intervalMonths").value = String(view.plan.intervalMonths);
      byId("c-termMonths").value = String(view.plan.termMonths);
      byId("c-value").value = view.value.text.replace(/[^0-9.]/g, "");
    }
    previewPlan();
    byId("contract-form-panel").scrollIntoView({ block: "start" });
  }

  function addDay(iso) {
    var d = new Date(iso + "T00:00:00Z");
    d.setUTCDate(d.getUTCDate() + 1);
    return d.toISOString().slice(0, 10);
  }

  /* A local echo of the server's rule, so the operator sees the count before saving.
     The server's schedule is the one that counts. */
  function previewPlan() {
    var start = byId("c-startDate").value;
    var interval = Number(byId("c-intervalMonths").value);
    var term = Number(num("c-termMonths"));
    var out = byId("plan-preview");
    if (!start || !interval || !term || term < 1) { out.textContent = ""; return; }
    var d = new Date(start + "T00:00:00Z");
    var last = new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + term, 1));
    last.setUTCDate(Math.min(d.getUTCDate(), new Date(Date.UTC(last.getUTCFullYear(), last.getUTCMonth() + 1, 0)).getUTCDate()));
    last.setUTCDate(last.getUTCDate() - 1);
    var n = 0, dates = [];
    for (var i = 0; ; i++) {
      var due = new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + i * interval, 1));
      var dim = new Date(Date.UTC(due.getUTCFullYear(), due.getUTCMonth() + 1, 0)).getUTCDate();
      due.setUTCDate(Math.min(d.getUTCDate(), dim));
      if (due > last) break;
      n++;
      if (dates.length < 3) dates.push(due.toISOString().slice(0, 10));
      if (n > 600) break;
    }
    out.textContent = n + " visit(s) promised, from " + dates.join(", ")
      + (n > 3 ? " and so on" : "") + " — cover to " + last.toISOString().slice(0, 10)
      + (term % interval ? ". The interval does not divide the term, so there is cover left over after the last visit." : "");
  }

  function formBody() {
    return {
      customer: byId("c-customer").value, phone: byId("c-phone").value, site: byId("c-site").value,
      assetKind: byId("c-assetKind").value, assetTag: byId("c-assetTag").value, notes: byId("c-notes").value,
      signedOn: byId("c-signedOn").value, startDate: byId("c-startDate").value,
      planLabel: byId("c-planLabel").value, intervalMonths: Number(byId("c-intervalMonths").value),
      termMonths: Number(num("c-termMonths")), value: byId("c-value").value
    };
  }

  function submitContract(ev) {
    ev.preventDefault();
    var b = formBody();
    var p;
    if (mode === "new") p = api("POST", "/api/contract", b);
    else if (mode === "edit") p = api("PUT", "/api/contract" + q({ id: view.id }), b);
    else if (mode === "correct") p = api("PUT", "/api/plan" + q({ id: view.id }), b);
    else p = api("POST", "/api/renew" + q({ id: view.id }), b);
    p.then(function (v) {
      show("contract-form-panel", false);
      flash(mode === "renew" ? "Renewed as " + v.id + "." : "Saved.", "ok");
      return refresh(v);
    }).catch(fail);
  }

  /* ---------- pipeline ---------- */

  function loadPipeline() {
    return api("GET", "/api/pipeline").then(function (p) {
      byId("pipeline-summary").textContent = p.count
        ? p.count + " position(s) · " + p.value.text + " if every one renews at the same amount · "
          + p.shortfallValue.text + " of it sits behind visits not delivered"
        : "Nothing to act on: no contract is inside a renewal window, expired, or short of a promised visit.";
      var t = byId("pipeline");
      clear(t);
      if (!p.count) return;
      t.appendChild(row(["Customer", "Equipment", "Why it is here", "Delivered", "Last contact", "Nudge",
        "Amount", ""], true));
      p.positions.forEach(function (x) {
        var open = button("Open", function () { openContract(x.contractId); });
        var why = el("div", "");
        why.appendChild(document.createTextNode(x.because));
        why.appendChild(el("div", "evidence", x.evidence));
        var tr = row([
          x.customer,
          x.asset,
          why,
          x.delivery.delivered + " / " + x.delivery.obligation
            + (x.delivery.shortfall ? " (short " + x.delivery.shortfall + ")" : ""),
          x.lastContactOn ? x.lastContactOn + " — " + x.lastContactWhat : "nothing recorded",
          x.nudgeState,
          { text: x.value.text, cls: "num" },
          open
        ]);
        if (x.delivery.shortfall) tr.className = "";
        t.appendChild(tr);
      });
    });
  }

  /* ---------- calendar ---------- */

  function monthEnd(firstIso) {
    var d = new Date(firstIso + "T00:00:00Z");
    return new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 0)).toISOString().slice(0, 10);
  }
  function shiftMonth(firstIso, by) {
    var d = new Date(firstIso + "T00:00:00Z");
    return new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + by, 1)).toISOString().slice(0, 10);
  }

  function loadCalendar() {
    var to = monthEnd(calFrom);
    return api("GET", "/api/calendar" + q({ from: calFrom, to: to })).then(function (c) {
      var d = new Date(calFrom + "T00:00:00Z");
      byId("cal-month").textContent = d.toLocaleString("en", { month: "long", year: "numeric", timeZone: "UTC" });
      byId("cal-summary").textContent = c.total
        ? c.total + " promised visit(s) this month · " + c.counts.DELIVERED + " delivered · "
          + c.open + " due now · " + c.notRecorded + " with nothing recorded"
        : "No visit is scheduled in this month. That is not a statement about anything outstanding.";
      drawCalendar(c, d);
    });
  }

  function drawCalendar(c, first) {
    var g = byId("calendar");
    clear(g);
    ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"].forEach(function (n) {
      g.appendChild(el("div", "dow", n));
    });
    var byDate = {};
    c.days.forEach(function (d) { byDate[d.date] = d.items; });
    var lead = (first.getUTCDay() + 6) % 7;              // Monday-first
    for (var i = 0; i < lead; i++) g.appendChild(el("div", "cell blank"));
    var days = new Date(Date.UTC(first.getUTCFullYear(), first.getUTCMonth() + 1, 0)).getUTCDate();
    for (var day = 1; day <= days; day++) {
      var iso = c.from.slice(0, 8) + String(day).padStart(2, "0");
      var cellEl = el("div", "cell" + (iso === meta.today ? " today" : ""));
      cellEl.appendChild(el("span", "d", day));
      (byDate[iso] || []).forEach(function (it) {
        var s = el("span", "it " + COLOUR[it.status],
          it.customer + " · " + it.asset + " (" + it.slot + "/" + it.ofSlots + ") " + it.statusLabel);
        s.title = it.customer + " — " + it.asset + (it.site ? " — " + it.site : "")
          + " — visit " + it.slot + " of " + it.ofSlots + " — " + it.statusLabel
          + (it.visitDate ? " — asserted " + it.visitDate : "");
        cellEl.appendChild(s);
      });
      g.appendChild(cellEl);
    }
  }

  /* ---------- wiring ---------- */

  byId("new-contract").addEventListener("click", function () { openForm("new"); });
  byId("edit-contract").addEventListener("click", function () { openForm("edit"); });
  byId("correct-plan").addEventListener("click", function () { openForm("correct"); });
  byId("renew-contract").addEventListener("click", function () { openForm("renew"); });
  byId("contract-cancel").addEventListener("click", function () { show("contract-form-panel", false); });
  byId("contract-form").addEventListener("submit", submitContract);
  ["c-startDate", "c-intervalMonths", "c-termMonths"].forEach(function (id) {
    byId(id).addEventListener("change", previewPlan);
    byId(id).addEventListener("input", previewPlan);
  });

  byId("toggle-settings").addEventListener("click", function () {
    var p = byId("settings-panel");
    p.hidden = !p.hidden;
    if (!p.hidden) fillSettings();
  });
  byId("settings-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    api("PUT", "/api/params", {
      firmName: byId("p-firmName").value,
      nudgeWindows: num("p-nudgeWindows"),
      graceDays: Number(num("p-graceDays")),
      currency: byId("p-currency").value
    }).then(function () {
      flash("Settings saved.", "ok");
      return view ? openContract(view.id).then(loadState) : loadState();
    }).catch(fail);
  });

  byId("visit-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    var sup = num("v-supersedes");
    api("POST", "/api/visit" + q({ id: view.id }), {
      slot: Number(byId("v-slot").value),
      outcome: byId("v-outcome").value,
      visitDate: byId("v-visitDate").value,
      technician: byId("v-technician").value,
      note: byId("v-note").value,
      supersedes: sup ? Number(sup) : 0
    }).then(function (v) {
      byId("v-note").value = "";
      byId("v-supersedes").value = "";
      flash("Appended to the register. Nothing was overwritten.", "ok");
      return refresh(v);
    }).catch(fail);
  });

  byId("close-form").addEventListener("submit", function (ev) {
    ev.preventDefault();
    api("POST", "/api/close" + q({ id: view.id }), {
      date: byId("x-date").value, reason: byId("x-reason").value
    }).then(function (v) {
      flash("Closed. Visits that never fell due are still counted against what was promised.", "ok");
      return refresh(v);
    }).catch(fail);
  });

  byId("cal-prev").addEventListener("click", function () {
    calFrom = shiftMonth(calFrom, -1);
    loadCalendar().catch(fail);
  });
  byId("cal-next").addEventListener("click", function () {
    calFrom = shiftMonth(calFrom, 1);
    loadCalendar().catch(fail);
  });

  loadState().catch(fail);
})();
