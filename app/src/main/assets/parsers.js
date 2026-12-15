/* Bilirec's JSONL/XML times are seconds since the start of this video segment. */
(function (root) {
  "use strict";

  function finiteNumber(value, fallback) {
    if (typeof value !== "number" && typeof value !== "string") return fallback;
    if (typeof value === "string" && !value.trim()) return fallback;
    var result = Number(value);
    return Number.isFinite(result) ? result : fallback;
  }

  function positive(value, fallback) {
    var number = finiteNumber(value, 0);
    return number > 0 ? number : fallback;
  }

  function string(value) {
    return typeof value === "string" ? value : "";
  }

  function hexColor(value) {
    if (typeof value !== "string") return undefined;
    if (/^#[0-9a-f]{6}$/i.test(value)) return value.toLowerCase();
    if (/^#[0-9a-f]{3}$/i.test(value)) {
      return "#" + value.slice(1).replace(/./g, function (c) { return c + c; }).toLowerCase();
    }
    return undefined;
  }

  function chatColor(value) {
    var hex = hexColor(value);
    if (hex) return hex;
    var numeric = finiteNumber(value, 0xffffff);
    return "#" + ("000000" + (numeric & 0xffffff).toString(16)).slice(-6);
  }

  function senderName(row) {
    return string(row.user) || string(row.uname) || string(row.username) || string((row.user_info || {}).uname);
  }

  function validUid(value) {
    if (typeof value !== "string" && !Number.isSafeInteger(value)) return "";
    return /^[1-9]\d*$/.test(String(value)) ? String(value) : "";
  }

  function senderUid(row) {
    var info = row.user_info || {};
    return validUid(row.uid) || validUid(row.user_id) ||
      ((!info.uname || senderName(row) === info.uname) ? validUid(info.uid) : "");
  }

  function badgeText(value) {
    return Array.from(string(value).replace(/\s+/g," ").trim()).slice(0,48).join("");
  }

  function senderBadges(row, event) {
    var info=row.user_info || {}, badges=[];
    if (info.uname && info.uname!==event.user) info={};
    var medal=row.medal_info || {};
    var medalName=badgeText(row.medal_name) || badgeText(medal.medal_name);
    if (medalName) {
      var level=finiteNumber(row.medal_level,finiteNumber(medal.medal_level,0));
      var medalLevel=Number.isInteger(level) && level>0 ? level : 0;
      badges.push({kind:"medal",name:medalName,level:medalLevel,text:medalName+(medalLevel ? " "+level+"级" : "")});
    }

    var guard=finiteNumber(row.guard_level,finiteNumber(info.guard_level,
      event.type==="guard" ? finiteNumber(row.level,0) : 0));
    var rank=({1:"总督",2:"提督",3:"舰长"})[guard];
    if (rank) badges.push({kind:"guard",text:rank});
    if (row.admin===true || row.admin===1 || row.admin==="1" || row.admin==="true" ||
        info.manager===true || info.manager===1)
      badges.push({kind:"admin",text:"房管"});
    return badges;
  }

  function recordSender(ids, row) {
    var name = senderName(row), uid = senderUid(row);
    if (!name || !uid) return;
    if (!ids.has(name)) ids.set(name,uid);
    else if (ids.get(name) !== uid) ids.set(name,"");
  }

  function resolveSenders(events, ids) {
    events.forEach(function (event) {
      if (event.uid || !ids.get(event.user) || /\*{2,}/.test(event.user) || event.user === "匿名用户") return;
      event.uid = ids.get(event.user);
      event.uidMatched = true;
    });
  }

  function buildEvent(row, id) {
    var time = finiteNumber(row.ts, -1);
    if (time < 0) return null;
    var info = row.user_info || {};
    var event = {
      id: id,
      time: time,
      user: senderName(row)
    };
    switch (row.type) {
      case "danmaku":
        event.type = "chat";
        event.text = string(row.text) || (row.emoticon_url ? "[表情]" : "");
        if (!event.text) return null;
        event.mode = ({4: "bottom", 5: "top", 6: "reverse"})[finiteNumber(row.mode, 1)] || "scroll";
        if (row.emoticon_url) event.emoteUrl = string(row.emoticon_url);
        if (row.emoticon_unique) event.emoteUnique = string(row.emoticon_unique);
        if (row.dm_type) event.dmType = finiteNumber(row.dm_type,0);
        event.fontSize = positive(row.font_size, 25);
        event.color = chatColor(row.color);
        break;
      case "super_chat":
        event.type = "sc";
        event.text = string(row.message);
        event.price = Math.max(0, finiteNumber(row.price, 0));
        event.duration = positive(row.time, 4.5);
        event.backgroundColor = hexColor(row.background_color);
        event.backgroundBottomColor = hexColor(row.background_bottom_color);
        event.backgroundPriceColor = hexColor(row.background_price_color);
        event.messageFontColor = hexColor(row.message_font_color);
        event.nameColor = hexColor(row.name_color) || hexColor(info.name_color);
        break;
      case "gift":
        event.type = "gift";
        event.text = string(row.gift_name) || string(row.giftName) || "礼物";
        event.count = positive(row.gift_count, positive(row.num, 1));
        event.duration = 3;
        break;
      case "guard":
        event.type = "guard";
        event.level = finiteNumber(row.level, finiteNumber(row.guard_level, 3));
        event.text = ({1: "总督", 2: "提督", 3: "舰长"})[event.level] || "大航海";
        event.count = positive(row.count, positive(row.num, 1));
        event.duration = 10;
        break;
      default:
        return null;
    }
    var uid = senderUid(row);
    if (uid) event.uid = uid;
    var badges=senderBadges(row,event);
    if (badges.length) event.senderBadges=badges;
    return event;
  }

  function jsonlReader() {
    var events = [];
    var ids = new Map();
    var skipped = 0;
    var meta = false;
    function write(source) {
      var cursor = 0;
      while (cursor < source.length) {
        var end = source.indexOf("\n", cursor);
        if (end < 0) end = source.length;
        var line = source.slice(cursor, end).trim();
        cursor = end + 1;
        if (!line) continue;
        if (/"(?:uid|user_id)"\s*:\s*\d{16,}/.test(line)) {
          // Keep long integer literals exact without changing quoted chat text.
          line = line.replace(/"(?:\\.|[^"\\])*"(?:\s*:\s*(\d{16,})(?=\s*[,}]))?/g,function(token,digits) {
            return digits && /^"(?:uid|user_id)"\s*:/.test(token) ? token.slice(0,-digits.length)+'"'+digits+'"' : token;
          });
        }
        var row;
        try { row = JSON.parse(line); } catch (error) { skipped++; continue; }
        if (row && row.type === "meta") {
          meta = true;
          if (/^[1-9]\d*$/.test(String(row.room_id))) events.roomId = String(row.room_id);
          continue;
        }
        if (row) recordSender(ids,row);
        var event = row && buildEvent(row, events.length);
        if (event) events.push(event);
        else skipped++;
      }
    }
    function finish() {
      if (!events.length && (!meta || skipped > 0)) {
        throw new Error("未读到 Bilirec 弹幕记录，请选择 JSONL 或 XML 文件。");
      }
      resolveSenders(events,ids);
      events.skippedRows = skipped;
      return events;
    }
    return {write:write,finish:finish};
  }

  function parseJsonLines(source) {
    var reader=jsonlReader();
    reader.write(source);
    return reader.finish();
  }

  function parseXml(source) {
    if (/<!DOCTYPE\s/i.test(source)) throw new Error("请选择不含 DTD 的录播弹幕 XML。");
    var doc = new DOMParser().parseFromString(source, "application/xml");
    if (doc.getElementsByTagName("parsererror").length) throw new Error("弹幕 XML 不完整或格式有误。");
    if (!doc.documentElement || doc.documentElement.tagName !== "i") {
      throw new Error("文件缺少 Bilirec 弹幕 XML 的 i 根节点。");
    }
    var events = [];
    var skipped = 0;
    var nodes = doc.documentElement.children;
    var ids = new Map();
    var recorderXml = doc.getElementsByTagName("BililiveRecorderRecordInfo").length > 0 ||
      doc.getElementsByTagName("BililiveRecorder").length > 0;
    for (var i = 0; i < nodes.length; i++) {
      var node = nodes[i];
      var row = {type:node.tagName, user:node.getAttribute("user"), uid:node.getAttribute("uid"), ts:node.getAttribute("ts")};
      switch (node.tagName) {
        case "BililiveRecorderRecordInfo":
          var roomId = node.getAttribute("roomid");
          if (/^[1-9]\d*$/.test(roomId || "")) events.roomId = roomId;
          continue;
        case "d":
          var fields = (node.getAttribute("p") || "").split(",");
          row.type = "danmaku";
          row.ts = fields[0];
          row.mode = fields[1];
          row.font_size = fields[2];
          row.color = fields[3];
          // Bilirec stores a decimal UID here. Generic Bilibili XML can store a user hash instead.
          if (recorderXml && !validUid(row.uid)) row.uid = fields[6];
          row.emoticon_url = node.getAttribute("emoticon_url");
          row.emoticon_unique = node.getAttribute("emoticon_unique");
          row.text = node.textContent;
          break;
        case "sc":
          row.type = "super_chat";
          row.message = node.textContent;
          row.price = node.getAttribute("price");
          row.time = node.getAttribute("time");
          row.background_color = node.getAttribute("background_color");
          row.background_bottom_color = node.getAttribute("background_bottom_color");
          row.background_price_color = node.getAttribute("background_price_color");
          row.message_font_color = node.getAttribute("message_font_color");
          row.name_color = node.getAttribute("name_color");
          break;
        case "gift":
          row.gift_name = node.getAttribute("giftname");
          row.gift_count = node.getAttribute("giftcount");
          break;
        case "guard":
          row.level = node.getAttribute("level");
          row.count = node.getAttribute("count");
          break;
        default:
          continue;
      }
      recordSender(ids,row);
      var event = buildEvent(row, events.length);
      if (event) events.push(event);
      else skipped++;
    }
    if (skipped && !events.length) throw new Error("弹幕 XML 中没有有效的互动记录。");
    resolveSenders(events,ids);
    events.skippedRows = skipped;
    return events;
  }

  function parseEvents(text, filename) {
    var source = string(text).trim();
    if (!source) throw new Error("弹幕文件为空。");
    var xml = source.charAt(0) === "<" || /\.xml$/i.test(filename || "");
    return finishEvents(xml ? parseXml(source) : parseJsonLines(source));
  }

  function finishEvents(events) {
    events.sort(function (a, b) { return a.time - b.time || a.id - b.id; });
    scheduleSc(events.filter(function (e) { return e.type === "sc"; }));
    return events;
  }

  // Keep the web player's cover / park / restore rules on the video clock.
  // Store visibility intervals with the normalized SC so that a seek, a
  // restarted export segment and live playback all reconstruct the same stack.
  function scheduleSc(items) {
    var edges = [], holds = new Map(), seats = [0,0,0,0,0];
    items.forEach(function (event, index) {
      event.scWindows = [];
      var life = event.duration > 0 ? event.duration : 4.5;
      // A six-card simultaneous burst cannot fit in five places. Guarantee
      // each first appearance a readable turn, even under continuous arrivals.
      var seat = seats.indexOf(Math.min.apply(null,seats));
      var admit = Math.max(event.time,seats[seat]);
      var readableUntil = admit + Math.min(2.4,life);
      holds.set(event,readableUntil);
      seats[seat] = readableUntil;
      var end = Math.max(event.time+life,readableUntil);
      event.scEnd = end;
      edges.push({time:admit, incoming:event, order:index}, {time:end, incoming:null, order:index});
    });
    edges.sort(function (a,b) {return a.time - b.time || a.order - b.order;});
    var active = [], parked = [];
    function display(a,b) {return b.price-a.price || a.time-b.time || a.id-b.id;}
    function restore(a,b) {return b.price-a.price || b.time-a.time || b.id-a.id;}
    function alive(e,time) {return e.scEnd > time;}
    function park(e) {
      var i = parked.length;
      parked.push(e);
      while (i > 0) {
        var parent = (i-1) >> 1;
        if (restore(parked[parent],e) <= 0) break;
        parked[i] = parked[parent]; i = parent;
      }
      parked[i] = e;
    }
    function takeParked() {
      var first = parked[0], tail = parked.pop();
      if (parked.length) {
        var i = 0;
        while (2*i + 1 < parked.length) {
          var child = 2*i + 1;
          if (child+1 < parked.length && restore(parked[child+1],parked[child]) < 0) child++;
          if (restore(tail,parked[child]) <= 0) break;
          parked[i] = parked[child]; i = child;
        }
        parked[i] = tail;
      }
      return first;
    }
    for (var pos = 0; pos < edges.length;) {
      var time = edges[pos].time, incoming = [];
      do {
        if (edges[pos].incoming) incoming.push(edges[pos].incoming);
        pos++;
      } while (pos < edges.length && edges[pos].time === time);
      var next = active.filter(function (e) {return alive(e,time);});
      if (next.length + incoming.length > 5) {
        var toPark = next.length + incoming.length - 5;
        next = next.filter(function (e) {
          if (toPark > 0 && holds.get(e) <= time) { toPark--; park(e); return false; }
          return true;
        });
      }
      next = next.concat(incoming);
      while (next.length < 5 && parked.length) {
        var restored = takeParked();
        if (alive(restored,time)) next.push(restored);
      }
      next.sort(display);
      active.forEach(function (e) {
        if (next.indexOf(e) < 0) e.scWindows[e.scWindows.length-1][1] = time;
      });
      next.forEach(function (e) {
        if (active.indexOf(e) < 0) e.scWindows.push([time,e.scEnd]);
      });
      active = next;
    }
  }

  function parseTime(value) {
    var match = /^(?:(\d+):)?(\d{2}):(\d{2})[.,](\d{1,3})$/.exec(value);
    if (!match || +match[2] > 59 || +match[3] > 59) return NaN;
    return Number(match[1] || 0) * 3600 + Number(match[2]) * 60 +
      Number(match[3]) + Number("0." + match[4]);
  }

  function captionText(raw) {
    // Strip recognized cue markup before unescaping; encoded angle brackets stay literal.
    var plain = raw.replace(/<br\s*\/?\s*>/gi, "\n")
      .replace(/<\/?(?:b|i|u|c(?:\.[^\s>]+)*|ruby|rt|v|lang|font)(?:\s[^>]*)?>/gi, "")
      .replace(/<(?:\d+:)?\d{2}:\d{2}[.,]\d{3}>/g, "");
    var entities = {amp:"&",lt:"<",gt:">",quot:'"',apos:"'",nbsp:"\u00a0",lrm:"\u200e",rlm:"\u200f"};
    return plain.replace(/&(amp|lt|gt|quot|apos|nbsp|lrm|rlm|#\d+|#x[\da-f]+);/gi, function (whole, ref) {
      if (ref[0] !== "#") return entities[ref.toLowerCase()];
      var value = ref[1].toLowerCase() === "x" ? parseInt(ref.slice(2), 16) : Number(ref.slice(1));
      return value > 0 && value <= 0x10ffff && !(value >= 0xd800 && value <= 0xdfff)
        ? String.fromCodePoint(value) : whole;
    }).trim();
  }

  function parseSubtitles(text,filename) {
    var source = string(text).trim().replace(/\r\n?/g, "\n");
    if (!source) throw new Error("字幕文件为空。");
    var blocks = source.split(/\n[^\S\n]*\n+/);
    var hasHeader = /^WEBVTT(?:\s|$)/.test(source);
    var cues = [];
    var skipped = 0;
    for (var i = 0; i < blocks.length; i++) {
      var lines = blocks[i].split("\n");
      if (i === 0 && hasHeader) continue;
      if (/^(?:NOTE|STYLE|REGION)(?:\s|$)/.test(lines[0])) continue;
      var index = lines[0].indexOf("-->") >= 0 ? 0 : 1;
      var timing = /^\s*(\S+)\s+-->\s+(\S+)(?:\s.*)?$/.exec(lines[index] || "");
      if (!timing) { skipped++; continue; }
      var start = parseTime(timing[1]);
      var end = parseTime(timing[2]);
      var body = captionText(lines.slice(index + 1).join("\n"));
      if (!Number.isFinite(start) || !Number.isFinite(end) || end < start || !body) {
        skipped++;
        continue;
      }
      if (end > start) cues.push({start:start, end:end, text:body, id:i});
    }
    if (!cues.length && (!hasHeader || skipped)) {
      throw new Error("未读到有效字幕，请选择 WebVTT 或 SRT 文件。");
    }
    cues.sort(function (a, b) { return a.start - b.start || a.id - b.id; });
    cues.skippedRows = skipped;
    cues.isVtt = hasHeader || /\.vtt$/i.test(filename || '');
    return cues;
  }

  var api = {parseEvents:parseEvents, parseSubtitles:parseSubtitles, scheduleSc:scheduleSc, jsonlReader:jsonlReader,
    finishEvents:finishEvents};
  if (typeof module === "object" && module.exports) module.exports = api;
  if (root) root.BilirecFiles = api;
})(typeof self !== "undefined" ? self : null);
