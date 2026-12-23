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

package cherry.sidedoor.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

/** API の JSON の読み書き。対象アプリの設定に左右されないよう、専用の {@link JsonMapper} を使う。 */
public class ApiJson {

    private final JsonMapper mapper;

    private final ObjectWriter prettyWriter;

    public ApiJson(@Nullable ClassLoader classLoader) {
        // 桁の多い数値も、値を変えずに扱う。
        JsonFactory factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder().maxNumberLength(Integer.MAX_VALUE).build())
                .build();
        mapper = JsonMapper.builder(factory)
                .findAndAddModules(classLoader)
                .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS, DateTimeFeature.WRITE_DURATIONS_AS_TIMESTAMPS)
                .build();
        prettyWriter = mapper.writer()
                .with(new DefaultPrettyPrinter().withObjectIndenter(new DefaultIndenter("  ", "\n")));
    }

    String format(Object value) {
        return mapper.writeValueAsString(value);
    }

    /** 整形した JSON にする。{@code @JsonRawValue} などで正しくない JSON が出力されたときは、例外にする。 */
    String formatPretty(@Nullable Object value) {
        String text = prettyWriter.writeValueAsString(value);
        if (mapper.readTree(text).isMissingNode()) {
            throw new IllegalStateException("JSON が出力されませんでした");
        }
        return text;
    }

    /** 要求の本文を読む。 */
    JsonNode read(HttpServletRequest request) throws IOException {
        if (!isJson(request.getContentType())) {
            throw new SidedoorException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "Content-Type は application/json としてください");
        }
        byte[] body = request.getInputStream().readAllBytes();
        try {
            JsonNode node = mapper.readTree(body);
            if (node.isObject()) {
                return node;
            }
        } catch (JacksonException e) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST, "本文の JSON が正しくありません: " + e.getOriginalMessage(), e);
        }
        throw new SidedoorException(ErrorCode.INVALID_REQUEST, "本文は JSON のオブジェクトとしてください");
    }

    private static boolean isJson(@Nullable String contentType) {
        if (contentType == null) {
            return false;
        }
        try {
            return MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
        } catch (InvalidMediaTypeException e) {
            return false;
        }
    }

    void write(HttpServletResponse response, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
        response.getOutputStream().flush();
    }
}
