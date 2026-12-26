/*
 * Copyright 2026 agwlvssainokuni
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package cherry.sidedoor.generate;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * 記録から作る、条件付きのスクリプトの形。コメントに続けて、引数で分ける関数と、その呼出しを書く。
 *
 * @param comments 先頭のコメントの行。空行もありうる
 * @param body 関数の中身。どの行も改行で終わる
 */
record ConditionalScript(List<String> comments, String body) {

    /** 引数で分ける文の字下げ。 */
    static final int INDENT = 2;

    /** 条件の途中で改行した行の字下げ。 */
    static final int CONTINUATION = 6;

    private static final String FUNCTION = "const recorded = () => {";

    private static final String OTHERWISE = "  return proceed()  // 記録にない引数では、元の処理を行う\n";

    private static final String END = "}";

    private static final String CALL = "recorded()";

    private static final String STRING = "\"(?:[^\"\\\\\\n]|\\\\.)*+\"";

    private static final String CONDITION = "(?:" + STRING
            + "|\\n(?= {6})|\\)(?! (?:return|throw) )|[^\"'`/\\n;{})])*+";

    /** 記録した値を表す式。引数を使う式やコメントなど、人が書いたものには当てはまらない。 */
    private static final String RESULT = "(?:" + STRING + "|\\n(?=  (?:  |[}\\]]))|[A-Za-z_]\\w*+(?=:)|\\.[A-Za-z_]\\w*+"
            + "|\\b(?:new|null|true|false|undefined|NaN|Infinity|Java|Map|make)\\b|[0-9][\\w.]*+|[ ,:()\\[\\]{}-])*+";

    /** 空行と、1行のコメント。 */
    private static final String BLANK = "(?:\\s|//.*)*+";

    /** 作られたままの形の文。次に別の文が続くか、関数が終わるときだけ、範囲がはっきりする。 */
    private static final String BRANCH = "^  if \\((?<condition>" + CONDITION + ")\\) (?:return|throw) " + RESULT
            + "\\n(?=" + BLANK + "(?:if \\(|return\\b|throw\\b|\\z))";

    /** 次の行にかかる、人が書いた {@code if} や {@code else} などと、その次の行。 */
    private static final String CONTROL = "^[ }]*+(?:if|else|for|while)\\b(?!.*\\b(?:return|throw)\\b).*\\n" + BLANK + ".*";

    /** 複数行のコメントとテンプレートリテラル。どこで終わるかは調べず、残りのすべてとみなす。 */
    private static final String MULTILINE = "(?:/\\*|`)[\\s\\S]*+";

    /** 関数の中身から、{@link #BRANCH} を探す。ほかのものは、その中の行を文と取り違えないよう、読み飛ばすためにある。 */
    private static final Pattern STATEMENT = Pattern
            .compile("(?m)" + BRANCH + "|^ *//.*|" + CONTROL + "|" + MULTILINE);

    /** セミコロンのない文の後に置くと、その文の続きになる始まり方。 */
    private static final Pattern CONTINUING = Pattern
            .compile("(?:\\s|//.*|/\\*[\\s\\S]*?\\*/)*+[(\\[`+/-]");

    /** 引数で分ける文。 */
    static String branch(String condition, String statement) {
        return "  if (%s) %s\n".formatted(condition, statement);
    }

    /** {@link #branch(String, String)} の文から作る。どれにも当てはまらない引数では、元の処理を行う。 */
    static ConditionalScript of(List<String> branches) {
        return new ConditionalScript(List.of(), String.join("", branches) + OTHERWISE);
    }

    /** スクリプトを読む。この形でなければ null。関数の中身は、人が直していてもよい。 */
    static @Nullable ConditionalScript parse(String script) {
        List<String> lines = script.stripTrailing().lines().toList();
        int start = (int) lines.stream().takeWhile(line -> line.isBlank() || line.strip().startsWith("//")).count();
        int end = lines.size() - 2;
        if (start >= end || !lines.get(start).stripTrailing().equals(FUNCTION)
                || !lines.get(end).stripTrailing().equals(END) || !lines.get(end + 1).equals(CALL)
                || lines.stream().filter(line -> line.strip().equals(FUNCTION)).count() > 1) {
            return null;
        }
        return new ConditionalScript(lines.subList(0, start),
                lines.subList(start + 1, end).stream().map(line -> line + "\n").collect(Collectors.joining()));
    }

    /**
     * 新しく作ったものの条件を、先頭に書き足す。まったく同じ条件の文があれば、新しいほうだけを残す。
     *
     * @param made {@link #of} で作ったままのもの
     */
    ConditionalScript with(ConditionalScript made) {
        String branches = made.body.substring(0, made.body.length() - OTHERWISE.length());
        Set<String> conditions = STATEMENT.matcher(branches).results().map(found -> found.group("condition"))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        String rest = STATEMENT.matcher(body).replaceAll(found -> {
            String condition = found.group("condition");
            return condition != null && conditions.contains(condition) ? "" : Matcher.quoteReplacement(found.group());
        });
        return new ConditionalScript(
                Stream.concat(comments.stream(), made.comments.stream()).map(String::stripTrailing).distinct().toList(),
                branches + (CONTINUING.matcher(rest).lookingAt() ? "  ;\n" : "") + rest);
    }

    String text() {
        return Stream.concat(comments.stream(), Stream.of(FUNCTION, body + END, CALL))
                .collect(Collectors.joining("\n"));
    }
}
