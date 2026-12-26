// 元の処理を動かし、すでに評価済みだったときだけ、登録できたことにして Posted を返す。
const result = proceed()
result instanceof Java.type('cherry.sidedoor.demo.shop.repository.ReviewResult$AlreadyPosted')
  ? make('cherry.sidedoor.demo.shop.repository.ReviewResult$Posted', {review: arg0})
  : result
