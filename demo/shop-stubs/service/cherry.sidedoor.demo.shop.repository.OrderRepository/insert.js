// 元の処理を動かし、同じ注文番号がすでにあったときだけ、登録できたことにする。
try {
  proceed()
} catch (e) {
  if (!(e instanceof Java.type('org.springframework.dao.DuplicateKeyException'))) throw e
}
