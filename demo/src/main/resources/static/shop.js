'use strict';

const STATUS_TEXT = { ACCEPTED: '受付済み', SHIPPED: '出荷済み', CANCELLED: '取消し済み' };
const MAX_RESULTS = 50;
const yen = new Intl.NumberFormat('ja-JP');

const $ = (id) => document.getElementById(id);
const orderForm = $('order-form');
const shipForm = $('ship-form');
const cancelForm = $('cancel-form');
const reviewForm = $('review-form');

/** 最後に取得した在庫と注文。 */
let snapshot = { customers: [], staff: [], stocks: [], orders: [], reviews: [] };
/**
 * この画面から送った注文番号。注文が取り消されても、初期の状態に戻しても、新しい注文番号に使い回さない。
 * その番号に当てたスタブが残っていると、初めての注文のつもりでも効いてしまうため。
 */
const sentOrderNos = new Set();

function el(tag, text, className) {
  const e = document.createElement(tag);
  if (text !== undefined) e.textContent = text;
  if (className) e.className = className;
  return e;
}

function money(value) {
  return yen.format(Number(value)) + '円';
}

/** 通信して、状態コードと本文(JSON でなければ null)を返す。通信できなければ network を立てる。 */
async function call(method, path, body, headers) {
  try {
    const init = { method, headers: { Accept: 'application/json', ...headers } };
    if (body !== undefined) {
      init.headers['Content-Type'] = 'application/json';
      init.body = JSON.stringify(body);
    }
    const response = await fetch(path, init);
    let data = null;
    try { data = await response.json(); } catch (e) { data = null; }
    return { status: response.status, ok: response.ok, data, network: false };
  } catch (e) {
    return { status: 0, ok: false, data: null, network: true };
  }
}

// ---- 結果 ----

function addResult(title, outcome, rows) {
  $('result-empty').hidden = true;
  const item = el('li', undefined, 'result ' + (outcome.ok ? 'ok' : 'ng'));
  const head = el('div', undefined, 'result-head');
  head.append(el('span', title, 'result-title'));
  const label = outcome.network ? '失敗 通信できません'
    : (outcome.ok ? '成功' : '失敗') + ' ' + outcome.status;
  head.append(el('span', label, 'badge'));
  item.append(head);
  const list = el('dl', undefined, 'result-body');
  for (const [name, value] of rows) {
    const row = el('div');
    row.append(el('dt', name), el('dd', value));
    list.append(row);
  }
  if (rows.length > 0) item.append(list);
  $('results').prepend(item);
  while ($('results').children.length > MAX_RESULTS) $('results').lastElementChild.remove();
  return item;
}

/** 一覧を取り直し、成功したのに反映されていなければ、結果に添える。取り直せなければ、分からないので何も添えない。 */
async function reloadAndCheck(item, isReflected, missing) {
  if (await reload() && item && !snapshot.orders.some(isReflected)) {
    item.append(el('p', '成功と返りましたが、' + missing
      + '。スタブが結果を差し替えたか、更新を取り消した可能性があります。', 'result-note'));
  }
}

function failureRows(outcome) {
  if (outcome.network) {
    return [['詳細', 'アプリに接続できません。アプリが止まっていないか確かめてください。']];
  }
  const detail = outcome.data && (outcome.data.detail || outcome.data.title);
  if (detail) return [['詳細', detail]];
  return [['詳細', outcome.status >= 500
    ? 'アプリの中でエラーが起きました。原因は、Web コンソールの「記録」(記録中のとき)か、アプリのログで確かめてください。'
    : '応答を読めませんでした。']];
}

function orderRows(order, extra) {
  return [['金額', money(order.amount)], ['商品', order.productCode + ' × ' + order.quantity], ...extra];
}

// ---- 一覧 ----

function fillSelect(select, items, value, label) {
  const previous = select.value;
  select.replaceChildren();
  for (const item of items) {
    const option = el('option', label(item));
    option.value = value(item);
    select.append(option);
  }
  if (items.some((item) => value(item) === previous)) select.value = previous;
}

function render() {
  fillSelect($('staff'), snapshot.staff, (s) => s.id, (s) => s.id + ' ' + s.name);
  fillSelect($('customer'), snapshot.customers, (c) => c.id, (c) => c.id + ' ' + c.name);
  fillSelect($('review-customer'), snapshot.customers, (c) => c.id, (c) => c.id + ' ' + c.name);
  fillSelect($('review-product'), snapshot.stocks, (s) => s.productCode, (s) => s.productCode + ' ' + s.name);
  fillSelect($('product'), snapshot.stocks, (s) => s.productCode,
    (s) => s.productCode + ' ' + s.name + '(' + money(s.unitPrice) + '、在庫 ' + s.quantity + ')');

  const stockRows = snapshot.stocks.map((s) => {
    const tr = el('tr');
    tr.append(el('td', s.productCode), el('td', s.name), el('td', money(s.unitPrice), 'num'),
      el('td', String(s.quantity), 'num'));
    return tr;
  });
  $('stock-rows').replaceChildren(...stockRows);

  const orderRowsNodes = snapshot.orders.map((o) => {
    const tr = el('tr');
    tr.append(el('td', o.orderNo), el('td', o.customerId), el('td', o.productCode),
      el('td', String(o.quantity), 'num'), el('td', money(o.amount), 'num'),
      el('td', STATUS_TEXT[o.status] || o.status), el('td', o.paymentNo), el('td', o.trackingNo || '-'));
    return tr;
  });
  $('order-rows').replaceChildren(...orderRowsNodes);
  $('order-empty').hidden = snapshot.orders.length > 0;
}

function setDataStatus(text, error) {
  const status = $('data-status');
  status.textContent = text;
  status.className = 'field-status' + (error ? ' error' : '');
}

async function reload() {
  const outcome = await call('GET', '/api/shop');
  if (!outcome.ok || !outcome.data) {
    setDataStatus('一覧を読み込めませんでした。アプリに接続できるか確かめて、再読込みしてください。', true);
    return false;
  }
  snapshot = outcome.data;
  setDataStatus('', false);
  render();
  return true;
}

/** まだ使っていない注文番号(A-001、A-002、…)のうち、最も小さいもの。 */
function newOrderNo() {
  const used = new Set([...snapshot.orders.map((o) => o.orderNo), ...sentOrderNos]);
  for (let n = 1; ; n++) {
    const no = 'A-' + String(n).padStart(3, '0');
    if (!used.has(no)) return no;
  }
}

// ---- 操作 ----

/** 操作する人を、要求ヘッダにする。選べていなければ付けない。 */
function staffHeader() {
  const id = $('staff').value;
  return id ? { 'X-Staff-Id': id } : undefined;
}

/**
 * 送っている間の二重の送信を防ぐ。ボタンを無効にするとフォーカスが外れ、続けて送り直せなくなるので、見た目だけ変える。
 */
async function once(form, send) {
  if (form.dataset.sending) return;
  form.dataset.sending = 'true';
  const button = form.querySelector('[type=submit]');
  button.setAttribute('aria-disabled', 'true');
  try {
    await send();
  } finally {
    delete form.dataset.sending;
    button.removeAttribute('aria-disabled');
  }
}

function required(input) {
  const empty = input.value.trim() === '';
  input.setAttribute('aria-invalid', empty ? 'true' : 'false');
  if (empty) input.focus();
  return !empty;
}

orderForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const orderNo = $('order-no');
  const quantity = $('quantity');
  if (!required(orderNo)) return;
  const count = Number(quantity.value);
  if (!Number.isInteger(count) || count < 1) {
    quantity.setAttribute('aria-invalid', 'true');
    quantity.focus();
    return;
  }
  quantity.setAttribute('aria-invalid', 'false');
  const no = orderNo.value.trim();
  await once(orderForm, async () => {
    sentOrderNos.add(no);
    const outcome = await call('POST', '/api/orders', {
      orderNo: no, customerId: $('customer').value, productCode: $('product').value, quantity: count,
    }, staffHeader());
    let item = null;
    if (outcome.ok && outcome.data) {
      item = addResult('注文 ' + no, outcome, orderRows(outcome.data, [['決済番号', outcome.data.paymentNo]]));
      $('ship-order-no').value = no;
    } else {
      addResult('注文 ' + no, outcome, failureRows(outcome));
    }
    await reloadAndCheck(item, (o) => o.orderNo === no, '注文の一覧にありません');
  });
});

shipForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const input = $('ship-order-no');
  if (!required(input)) return;
  const no = input.value.trim();
  await once(shipForm, async () => {
    const outcome = await call('POST', '/api/shipments', { orderNo: no }, staffHeader());
    let item = null;
    if (outcome.ok && outcome.data) {
      item = addResult('出荷 ' + no, outcome, orderRows(outcome.data, [['伝票番号', outcome.data.trackingNo]]));
    } else {
      addResult('出荷 ' + no, outcome, failureRows(outcome));
    }
    await reloadAndCheck(item, (o) => o.orderNo === no && o.status === 'SHIPPED', '注文の一覧では出荷済みになっていません');
  });
});

cancelForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const input = $('cancel-order-no');
  if (!required(input)) return;
  const no = input.value.trim();
  await once(cancelForm, async () => {
    const outcome = await call('POST', '/api/orders/' + encodeURIComponent(no) + '/cancellation', undefined,
      staffHeader());
    let item = null;
    if (outcome.ok && outcome.data) {
      item = addResult('取消し ' + no, outcome, orderRows(outcome.data, []));
    } else {
      addResult('取消し ' + no, outcome, failureRows(outcome));
    }
    await reloadAndCheck(item, (o) => o.orderNo === no && o.status === 'CANCELLED',
      '注文の一覧では取消し済みになっていません');
  });
});

reviewForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const customerId = $('review-customer').value;
  const productCode = $('review-product').value;
  const rating = Number($('review-rating').value);
  const title = '評価 ' + customerId + ' ' + productCode;
  await once(reviewForm, async () => {
    const outcome = await call('POST', '/api/reviews', { customerId, productCode, rating });
    let item = null;
    if (outcome.ok && outcome.data) {
      item = addResult(title, outcome, [['評価', String(outcome.data.rating)]]);
    } else {
      addResult(title, outcome, failureRows(outcome));
    }
    if (await reload() && item && !snapshot.reviews.some((r) => r.customerId === customerId
        && r.productCode === productCode)) {
      item.append(el('p', '成功と返りましたが、評価の一覧にありません。スタブが結果を差し替えたか、更新を取り消した可能性があります。',
        'result-note'));
    }
  });
});

$('new-order-no').addEventListener('click', () => {
  $('order-no').value = newOrderNo();
  $('order-no').setAttribute('aria-invalid', 'false');
});

$('reload').addEventListener('click', reload);

// ---- 初期の状態に戻す(確認は画面の中で行う) ----

const resetButton = $('reset');
const confirmBox = $('reset-confirm');

function closeConfirm() {
  confirmBox.hidden = true;
  resetButton.disabled = false;
  resetButton.focus();
}

resetButton.addEventListener('click', () => {
  confirmBox.hidden = false;
  resetButton.disabled = true;
  $('reset-no').focus();
});

$('reset-no').addEventListener('click', closeConfirm);

confirmBox.addEventListener('keydown', (event) => {
  if (event.key === 'Escape') closeConfirm();
});

$('reset-yes').addEventListener('click', async () => {
  for (const b of confirmBox.querySelectorAll('button')) b.disabled = true;
  const outcome = await call('POST', '/api/shop/reset');
  for (const b of confirmBox.querySelectorAll('button')) b.disabled = false;
  if (outcome.ok && outcome.data) {
    snapshot = outcome.data;
    render();
    $('order-no').value = newOrderNo();
    $('ship-order-no').value = '';
    $('cancel-order-no').value = '';
    addResult('初期の状態に戻す', outcome, [['内容', '在庫・注文・評価・決済と集荷の記録を戻しました']]);
  } else {
    addResult('初期の状態に戻す', outcome, failureRows(outcome));
  }
  closeConfirm();
});

// ---- 起動 ----

if (location.hostname && location.hostname !== 'localhost') {
  $('console-link').href = location.protocol + '//' + location.hostname + ':9090/';
}

reload().then(() => { $('order-no').value = newOrderNo(); });
