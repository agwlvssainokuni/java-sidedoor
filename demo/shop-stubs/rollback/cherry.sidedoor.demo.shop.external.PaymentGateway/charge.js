// 元の処理を動かし、同じ注文番号を決済済みだったときだけ、決済できたことにして受領書を返す。
let receipt
try {
  receipt = proceed()
} catch (e) {
  if (!(e instanceof Java.type('cherry.sidedoor.demo.shop.external.DuplicatePaymentException'))) throw e
  receipt = {paymentNo: 'PAY-' + arg0, orderNo: arg0, amount: arg1, paidAt: '2026-01-02T03:04:05'}
}
receipt
