// 決済はデータベースの外なので取り消せない。同じ注文番号でも成功する受領書を返す。
({paymentNo: 'PAY-STUB', orderNo: arg0, amount: arg1, paidAt: '2026-01-02T03:04:05'})
