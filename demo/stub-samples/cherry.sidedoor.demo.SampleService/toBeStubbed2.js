// 条件によって例外を投げる例。
if (arg0.getYear() < 2000) {
    const IllegalArgumentException = Java.type('java.lang.IllegalArgumentException');
    throw new IllegalArgumentException('古い日付です: ' + arg0);
}
'2001-02-03T04:05:06'
