(function () {
  'use strict';
  var key = 'replay.uiLanguage.v1';
  var tags = ['zh-CN', 'zh-HK', 'en', 'ja'];
  var languages = ['简体中文', '繁體中文', 'English', '日本語'];
  var source = String(window.ReplayUiCatalog || '').split('\n');
  var exact = Object.create(null);
  var templates = [];
  var ignored = '.eventTranslation, .eventText, #detailText, .recordingName, .br-chat-layers, .br-caption, .br-message-text, [data-user-content], video, script, style';
  var attrs = ['title','aria-label','aria-valuetext','placeholder','alt'];
  var memory = new WeakMap();
  var selected = '';
  try { selected = localStorage.getItem(key) || ''; } catch (unused) {}
  function normalize(value) {
    if (/^ja(?:-|$)/i.test(value)) return 'ja';
    if (/^zh(?:-|$)/i.test(value)) return /(?:hant|hk|mo|tw)/i.test(value) ? 'zh-HK' : 'zh-CN';
    return 'en';
  }
  function systemLanguage() {
    try { if (window.PlayerWindow && PlayerWindow.systemLanguageTag) return normalize(PlayerWindow.systemLanguageTag()); }
    catch (unused) {}
    return normalize(navigator.language || 'en');
  }
  var language = tags.indexOf(selected) >= 0 ? selected : systemLanguage();
  document.documentElement.lang = language;

  function escapeRegex(text) {
    return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  }
  source.forEach(function (line) {
    var fields = line.split('|').map(function (part) { return part.replace(/\\n/g, '\n'); });
    if (fields.length !== tags.length || !fields[0]) return;
    exact[fields[0]] = fields;
    if (fields[0].indexOf('{') < 0) return;
    var counter = [], parts = fields[0].split(/(\{\d+\})/g);
    var pattern = parts.map(function (part) {
      var found = /^\{(\d+)\}$/.exec(part);
      if (!found) return escapeRegex(part);
      counter.push(Number(found[1]));
      return '([\\s\\S]+?)';
    }).join('');
    templates.push({pattern:new RegExp('^' + pattern + '$'), slots:counter,
      literalLength:fields[0].replace(/\{\d+\}/g, '').length, row:fields});
  });
  templates.sort(function (a,b) { return b.literalLength-a.literalLength; });
  delete window.ReplayUiCatalog;
  var titleSource = document.title;
  document.title = text(titleSource);
  function interpolate(value, args) {
    return value.replace(/\{(\d+)\}/g, function (_, index) { return args[Number(index)] == null ? '' : args[Number(index)]; });
  }
  function text(value) {
    if (typeof value !== 'string' || language === 'zh-CN') return value;
    var index = tags.indexOf(language);
    var row = exact[value];
    if (row) return row[index];
    var match = /^(\s*)([\s\S]*?)(\s*)$/.exec(value);
    if (match && exact[match[2]]) return match[1] + exact[match[2]][index] + match[3];
    if (value.length < 1400 && /[\u3400-\u9fff]/.test(value)) {
      for (var i=0; i<templates.length; i++) {
        var entry = templates[i], capture = entry.pattern.exec(value);
        if (!capture) continue;
        var args = [];
        entry.slots.forEach(function (slot, position) { args[slot] = capture[position+1]; });
        return interpolate(entry.row[index], args);
      }
    }
    return value;
  }
  function format(value) {
    return interpolate(text(value), Array.prototype.slice.call(arguments, 1));
  }
  function localized(node, attr) {
    var element = attr ? node : node.parentElement;
    if (!element || element.closest(ignored) || (!attr && element.closest('textarea'))) return;
    var current = attr ? node.getAttribute(attr) : node.data;
    if (!current) return;
    var state = memory.get(node);
    if (!state) { state = Object.create(null); memory.set(node, state); }
    var slot = attr || 'text', previous = state[slot];
    var original = previous && current === previous.output ? previous.original : current;
    var output = text(original);
    state[slot] = {original:original, output:output};
    if (output === current) return;
    if (attr) node.setAttribute(attr, output);
    else node.data = output;
  }
  function walk(node) {
    if (node.nodeType === Node.TEXT_NODE) { localized(node); return; }
    if (node.nodeType !== Node.ELEMENT_NODE || node.closest(ignored)) return;
    attrs.forEach(function (attr) { if (node.hasAttribute(attr)) localized(node, attr); });
    for (var leaf=node.firstChild; leaf; leaf=leaf.nextSibling) walk(leaf);
  }
  var observer = new MutationObserver(function (mutations) {
    mutations.forEach(function (mutation) {
      if (mutation.type === 'characterData') localized(mutation.target);
      else if (mutation.type === 'attributes') localized(mutation.target, mutation.attributeName);
      else mutation.addedNodes.forEach(walk);
    });
  });
  var chooser, previousFocus, first, disabledSiblings;
  function show(initial) {
    if (chooser) return;
    first = !!initial;
    previousFocus = document.activeElement;
    chooser = document.createElement('div');
    chooser.className = 'appLanguageLayer';
    chooser.innerHTML = '<section class="appLanguageDialog" role="dialog" aria-modal="true" aria-labelledby="appLanguageTitle">' +
      '<h2 id="appLanguageTitle"></h2><form><fieldset><legend class="srOnly"></legend></fieldset>' +
      '<div class="appLanguageActions"><button type="button" class="quiet"></button><button type="submit" class="primary"></button></div></form></section>';
    var dialog = chooser.firstChild, form = dialog.querySelector('form'), fieldset = dialog.querySelector('fieldset');
    dialog.querySelector('h2').textContent = text('选择应用语言');
    dialog.querySelector('legend').textContent = text('应用语言');
    var cancel = dialog.querySelector('button[type=button]'), confirm = dialog.querySelector('button[type=submit]');
    cancel.textContent = text('取消');
    cancel.hidden = first;
    cancel.onclick = close;
    confirm.textContent = text(first ? '继续' : '应用');
    tags.forEach(function (tag, index) {
      var label = document.createElement('label'), radio = document.createElement('input'), name = document.createElement('span');
      radio.type = 'radio'; radio.name = 'appLanguage'; radio.value = tag; radio.checked = tag === language;
      name.textContent = languages[index]; name.lang = tag; name.dataset.userContent = '';
      label.appendChild(radio); label.appendChild(name); fieldset.appendChild(label);
    });
    form.onsubmit = function (event) {
      event.preventDefault();
      var option = fieldset.querySelector(':checked');
      if (option) choose(option.value);
    };
    disabledSiblings = [];
    Array.prototype.forEach.call(document.body.children, function (element) {
      if (/^(SCRIPT|STYLE|LINK)$/.test(element.tagName)) return;
      disabledSiblings.push([element, element.getAttribute('aria-hidden'), element.inert]);
      element.setAttribute('aria-hidden','true');
      if ('inert' in element) element.inert = true;
    });
    document.body.appendChild(chooser);
    chooser.addEventListener('keydown', function (event) {
      if (event.key === 'Escape' && !first) { close(); return; }
      if (event.key !== 'Tab') return;
      var selectedRadio = fieldset.querySelector(':checked');
      if (event.shiftKey && document.activeElement === selectedRadio) { event.preventDefault(); confirm.focus(); }
      else if (!event.shiftKey && document.activeElement === confirm) { event.preventDefault(); selectedRadio.focus(); }
    });
    fieldset.querySelector(':checked').focus();
  }
  function close() {
    if (!chooser) return;
    chooser.remove();
    chooser = null;
    disabledSiblings.forEach(function (item) {
      if (item[1] == null) item[0].removeAttribute('aria-hidden');
      else item[0].setAttribute('aria-hidden', item[1]);
      if ('inert' in item[0]) item[0].inert = item[2];
    });
    if (previousFocus && document.body.contains(previousFocus)) previousFocus.focus();
  }
  function choose(tag) {
    var wasFirst = !selected;
    selected = language = tag;
    try { localStorage.setItem(key, tag); } catch (unused) {}
    try { if (window.PlayerWindow && PlayerWindow.setAppLanguage) PlayerWindow.setAppLanguage(tag); } catch (unused) {}
    document.documentElement.lang = tag;
    document.title = text(titleSource);
    close();
    walk(document.body);
    document.dispatchEvent(new CustomEvent('replay-language-changed', {detail:{language:tag, first:wasFirst}}));
  }
  window.AppLanguage = {text:text, format:format, current:function () { return language; },
    ready:function () { return !!selected; }, show:function () { show(false); },
    back:function () { if (!chooser) return false; if (!first) close(); return true; }};
  var nativeConfirm = window.confirm.bind(window);
  window.confirm = function (message) {
    // The native confirmation handler routes these three actions by their unlocalized title.
    if (window.PlayerWindow && /^(?:取消下载|移除已下载录像|清除压制任务记录)\n/.test(message)) return nativeConfirm(message);
    return nativeConfirm(text(message));
  };
  document.addEventListener('DOMContentLoaded', function () {
    walk(document.body);
    observer.observe(document.body, {subtree:true, childList:true, characterData:true, attributes:true, attributeFilter:attrs});
    document.addEventListener('click', function (event) {
      if (event.target.closest('[data-open-app-language]')) show(false);
    });
    if (!selected) show(true);
  });
}());
