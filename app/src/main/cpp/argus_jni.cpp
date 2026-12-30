#include <jni.h>
#include <llama.h>

#include <algorithm>
#include <chrono>
#include <cstdint>
#include <limits>
#include <mutex>
#include <string>
#include <vector>

namespace {

std::mutex g_model_mutex;
std::once_flag g_backend_init_flag;

llama_model * g_model = nullptr;
llama_context * g_context = nullptr;
int32_t g_context_size = 0;

void ensure_backend_initialized() {
    std::call_once(g_backend_init_flag, []() {
        llama_backend_init();
    });
}

void unload_model_locked() {
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }

    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }

    g_context_size = 0;
}

jstring make_string(JNIEnv * env, const std::string & value) {
    return env->NewStringUTF(value.c_str());
}

/**
 * Преобразует стандартный UTF-8 в UTF-16 для JNI.
 * Это позволяет корректно возвращать в Kotlin в том числе emoji.
 */
jstring make_utf8_string(JNIEnv * env, const std::string & value) {
    std::vector<jchar> utf16;
    utf16.reserve(value.size());

    size_t i = 0;

    while (i < value.size()) {
        const uint8_t first = static_cast<uint8_t>(value[i]);

        uint32_t codepoint = 0;
        size_t width = 1;
        bool valid = true;

        if (first <= 0x7F) {
            codepoint = first;
        } else if ((first & 0xE0) == 0xC0) {
            codepoint = first & 0x1F;
            width = 2;
        } else if ((first & 0xF0) == 0xE0) {
            codepoint = first & 0x0F;
            width = 3;
        } else if ((first & 0xF8) == 0xF0) {
            codepoint = first & 0x07;
            width = 4;
        } else {
            valid = false;
        }

        if (valid && width > 1) {
            if (i + width > value.size()) {
                valid = false;
            } else {
                for (size_t j = 1; j < width; ++j) {
                    const uint8_t next =
                        static_cast<uint8_t>(value[i + j]);

                    if ((next & 0xC0) != 0x80) {
                        valid = false;
                        break;
                    }

                    codepoint =
                        (codepoint << 6) | (next & 0x3F);
                }
            }

            if (valid) {
                const uint32_t minimum =
                    width == 2 ? 0x80 :
                    width == 3 ? 0x800 : 0x10000;

                if (codepoint < minimum ||
                    codepoint > 0x10FFFF ||
                    (codepoint >= 0xD800 && codepoint <= 0xDFFF)) {
                    valid = false;
                }
            }
        }

        if (!valid) {
            codepoint = 0xFFFD;
            width = 1;
        }

        if (codepoint <= 0xFFFF) {
            utf16.push_back(static_cast<jchar>(codepoint));
        } else {
            codepoint -= 0x10000;

            utf16.push_back(
                static_cast<jchar>(0xD800 + (codepoint >> 10))
            );
            utf16.push_back(
                static_cast<jchar>(0xDC00 + (codepoint & 0x3FF))
            );
        }

        i += width;
    }

    if (utf16.size() >
        static_cast<size_t>(std::numeric_limits<jsize>::max())) {
        return nullptr;
    }

    return env->NewString(
        utf16.empty() ? nullptr : utf16.data(),
        static_cast<jsize>(utf16.size())
    );
}

/**
 * Передаёт последовательность токенов в контекст.
 * Последний токен получает logits для следующего шага генерации.
 */
int32_t decode_tokens_locked(
        const llama_token * tokens,
        int32_t count,
        int32_t first_position
) {
    if (g_context == nullptr || tokens == nullptr || count <= 0) {
        return -1;
    }

    llama_batch batch = llama_batch_init(count, 0, 1);

    if (batch.token == nullptr ||
        batch.pos == nullptr ||
        batch.n_seq_id == nullptr ||
        batch.seq_id == nullptr ||
        batch.logits == nullptr) {
        llama_batch_free(batch);
        return -2;
    }

    batch.n_tokens = count;

    for (int32_t i = 0; i < count; ++i) {
        if (batch.seq_id[i] == nullptr) {
            llama_batch_free(batch);
            return -3;
        }

        batch.token[i] = tokens[i];
        batch.pos[i] = static_cast<llama_pos>(first_position + i);
        batch.n_seq_id[i] = 1;
        batch.seq_id[i][0] = 0;
        batch.logits[i] = (i == count - 1) ? 1 : 0;
    }

    const int32_t result = llama_decode(g_context, batch);
    llama_batch_free(batch);

    return result;
}

} // namespace

/**
 * Информация о CPU/backend.
 */
extern "C"
JNIEXPORT jstring JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeBackendInfo(
        JNIEnv * env,
        jobject /* thiz */
) {
    ensure_backend_initialized();

    const char * info = llama_print_system_info();

    return env->NewStringUTF(
        info != nullptr ? info : "llama.cpp backend unavailable"
    );
}

/**
 * Загрузка GGUF и создание контекста.
 */
extern "C"
JNIEXPORT jstring JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeLoadModel(
        JNIEnv * env,
        jobject /* thiz */,
        jstring model_path,
        jint context_size,
        jint threads
) {
    if (model_path == nullptr) {
        return make_string(env, "Ошибка: путь к модели не задан");
    }

    if (context_size <= 0 || threads <= 0) {
        return make_string(env, "Ошибка: некорректные параметры загрузки");
    }

    const char * path_chars = env->GetStringUTFChars(model_path, nullptr);

    if (path_chars == nullptr) {
        return make_string(env, "Ошибка получения пути к модели");
    }

    const std::string path(path_chars);
    env->ReleaseStringUTFChars(model_path, path_chars);

    std::lock_guard<std::mutex> lock(g_model_mutex);

    if (g_model != nullptr || g_context != nullptr) {
        return make_string(
            env,
            "Модель уже загружена. Сначала выгрузите её."
        );
    }

    ensure_backend_initialized();

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;

    llama_model * new_model =
        llama_model_load_from_file(path.c_str(), model_params);

    if (new_model == nullptr) {
        return make_string(
            env,
            "Не удалось загрузить GGUF. Проверьте файл и свободную память."
        );
    }

    llama_context_params context_params =
        llama_context_default_params();

    context_params.n_ctx = static_cast<uint32_t>(context_size);
    context_params.n_batch = 512;
    context_params.n_ubatch = 512;
    context_params.n_threads = threads;
    context_params.n_threads_batch = threads;

    llama_context * new_context =
        llama_init_from_model(new_model, context_params);

    if (new_context == nullptr) {
        llama_model_free(new_model);

        return make_string(
            env,
            "Модель прочитана, но создать контекст не удалось. "
            "Возможно, недостаточно памяти."
        );
    }

    g_model = new_model;
    g_context = new_context;
    g_context_size = static_cast<int32_t>(context_size);

    const int vocab_size =
        llama_vocab_n_tokens(llama_model_get_vocab(g_model));

    return make_string(
        env,
        "Модель успешно загружена.\n"
        "Контекст: " + std::to_string(context_size) +
        "\nCPU-потоки: " + std::to_string(threads) +
        "\nРазмер словаря: " + std::to_string(vocab_size)
    );
}

/**
 * Проверка наличия модели и контекста.
 */
extern "C"
JNIEXPORT jboolean JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeIsModelLoaded(
        JNIEnv * /* env */,
        jobject /* thiz */
) {
    std::lock_guard<std::mutex> lock(g_model_mutex);

    return (
        g_model != nullptr &&
        g_context != nullptr
    ) ? JNI_TRUE : JNI_FALSE;
}

/**
 * Освобождение контекста и весов.
 */
extern "C"
JNIEXPORT void JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeUnloadModel(
        JNIEnv * /* env */,
        jobject /* thiz */
) {
    std::lock_guard<std::mutex> lock(g_model_mutex);
    unload_model_locked();
}


/**
 * Выполняет один независимый запрос к локальной модели.
 * Используется жадное декодирование: выбирается токен
 * с максимальным значением logits.
 */
extern "C"
JNIEXPORT jstring JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeGenerate(
        JNIEnv * env,
        jobject /* thiz */,
        jstring prompt,
        jint max_tokens
) {
    const auto total_start = std::chrono::steady_clock::now();

    if (prompt == nullptr) {
        return make_string(env, "Ошибка: запрос не задан");
    }

    if (max_tokens <= 0 || max_tokens > 512) {
        return make_string(
            env,
            "Ошибка: лимит генерации должен быть от 1 до 512 токенов"
        );
    }

    const char * prompt_chars =
        env->GetStringUTFChars(prompt, nullptr);

    if (prompt_chars == nullptr) {
        return make_string(env, "Ошибка получения текста запроса");
    }

    const std::string prompt_text(prompt_chars);
    env->ReleaseStringUTFChars(prompt, prompt_chars);

    if (prompt_text.empty()) {
        return make_string(env, "Ошибка: пустой запрос");
    }

    if (prompt_text.size() >
        static_cast<size_t>(std::numeric_limits<int32_t>::max())) {
        return make_string(env, "Ошибка: запрос слишком большой");
    }

    std::lock_guard<std::mutex> lock(g_model_mutex);

    if (g_model == nullptr || g_context == nullptr) {
        return make_string(
            env,
            "Ошибка: сначала загрузите языковую модель"
        );
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_model);

    if (vocab == nullptr) {
        return make_string(env, "Ошибка: словарь модели недоступен");
    }

    const auto tokenization_start = std::chrono::steady_clock::now();

    // Первый вызов определяет необходимое количество токенов.
    const int32_t token_count_result = llama_tokenize(
        vocab,
        prompt_text.c_str(),
        static_cast<int32_t>(prompt_text.size()),
        nullptr,
        0,
        true,
        true
    );

    if (token_count_result == std::numeric_limits<int32_t>::min()) {
        return make_string(env, "Ошибка: переполнение при токенизации");
    }

    const int64_t required_tokens =
        token_count_result < 0
            ? -static_cast<int64_t>(token_count_result)
            : static_cast<int64_t>(token_count_result);

    if (required_tokens <= 0 ||
        required_tokens > g_context_size) {
        return make_string(
            env,
            "Ошибка: запрос не помещается в контекст модели"
        );
    }

    std::vector<llama_token> prompt_tokens(
        static_cast<size_t>(required_tokens)
    );

    const int32_t actual_tokens = llama_tokenize(
        vocab,
        prompt_text.c_str(),
        static_cast<int32_t>(prompt_text.size()),
        prompt_tokens.data(),
        static_cast<int32_t>(prompt_tokens.size()),
        true,
        true
    );

    if (actual_tokens <= 0 ||
        actual_tokens > static_cast<int32_t>(prompt_tokens.size())) {
        return make_string(env, "Ошибка токенизации запроса");
    }

    prompt_tokens.resize(static_cast<size_t>(actual_tokens));

    const auto tokenization_end = std::chrono::steady_clock::now();
    const int64_t tokenization_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(
            tokenization_end - tokenization_start
        ).count();

    const int32_t prompt_token_count =
        static_cast<int32_t>(prompt_tokens.size());

    if (prompt_token_count >= g_context_size) {
        return make_string(
            env,
            "Ошибка: в контексте не осталось места для ответа"
        );
    }

    const int32_t generation_limit = std::min(
        static_cast<int32_t>(max_tokens),
        g_context_size - prompt_token_count
    );

    const auto prompt_processing_start =
        std::chrono::steady_clock::now();

    // Каждый тестовый запрос пока независим от предыдущего.
    llama_memory_t memory = llama_get_memory(g_context);

    if (memory == nullptr) {
        return make_string(env, "Ошибка доступа к памяти контекста");
    }

    llama_memory_clear(memory, true);

    // Обрабатываем длинный prompt частями не более 512 токенов.
    constexpr int32_t batch_limit = 512;

    for (int32_t offset = 0;
         offset < prompt_token_count;
         offset += batch_limit) {

        const int32_t count = std::min(
            batch_limit,
            prompt_token_count - offset
        );

        const int32_t decode_result = decode_tokens_locked(
            prompt_tokens.data() + offset,
            count,
            offset
        );

        if (decode_result != 0) {
            return make_string(
                env,
                "Ошибка: llama.cpp не смог обработать входные токены"
            );
        }
    }

    const auto prompt_processing_end = std::chrono::steady_clock::now();
    const int64_t prompt_processing_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(
            prompt_processing_end - prompt_processing_start
        ).count();

    const int32_t vocab_size = llama_vocab_n_tokens(vocab);

    if (vocab_size <= 0) {
        return make_string(env, "Ошибка: некорректный размер словаря");
    }

    const auto generation_start = std::chrono::steady_clock::now();

    std::string generated_text;
    int32_t generated_token_count = 0;

    for (int32_t generated = 0;
         generated < generation_limit;
         ++generated) {

        float * logits = llama_get_logits_ith(g_context, -1);

        if (logits == nullptr) {
            return make_string(
                env,
                "Ошибка: модель не вернула logits"
            );
        }

        // Greedy sampling: выбираем токен с максимальным logit.
        const float * best_logit =
            std::max_element(logits, logits + vocab_size);

        const llama_token next_token =
            static_cast<llama_token>(best_logit - logits);

        if (llama_vocab_is_eog(vocab, next_token)) {
            break;
        }

        ++generated_token_count;

        // Преобразуем токен в текст.
        std::vector<char> piece_buffer(256);

        int32_t piece_length = llama_token_to_piece(
            vocab,
            next_token,
            piece_buffer.data(),
            static_cast<int32_t>(piece_buffer.size()),
            0,
            true
        );

        if (piece_length < 0) {
            const int64_t required_piece =
                -static_cast<int64_t>(piece_length);

            if (required_piece <= 0 || required_piece > 1024 * 1024) {
                return make_string(
                    env,
                    "Ошибка: некорректный размер текстового токена"
                );
            }

            piece_buffer.resize(
                static_cast<size_t>(required_piece)
            );

            piece_length = llama_token_to_piece(
                vocab,
                next_token,
                piece_buffer.data(),
                static_cast<int32_t>(piece_buffer.size()),
                0,
                true
            );
        }

        if (piece_length < 0 ||
            piece_length > static_cast<int32_t>(piece_buffer.size())) {
            return make_string(
                env,
                "Ошибка преобразования токена в текст"
            );
        }

        if (piece_length > 0) {
            generated_text.append(
                piece_buffer.data(),
                static_cast<size_t>(piece_length)
            );
        }

        // Передаём выбранный токен обратно модели,
        // чтобы получить logits для следующего токена.
        if (generated + 1 < generation_limit) {
            const int32_t position =
                prompt_token_count + generated;

            const int32_t decode_result = decode_tokens_locked(
                &next_token,
                1,
                position
            );

            if (decode_result != 0) {
                return make_string(
                    env,
                    "Ошибка: не удалось продолжить генерацию"
                );
            }
        }
    }

    const auto generation_end = std::chrono::steady_clock::now();
    const auto total_end = std::chrono::steady_clock::now();

    const int64_t generation_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(
            generation_end - generation_start
        ).count();

    const int64_t total_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(
            total_end - total_start
        ).count();

    // Служебные показатели передаются отдельно от текста ответа.
    std::string result = generated_text;
    result += "\n";
    result += "\x1E" "ARGUS_METRICS|";
    result += std::to_string(prompt_token_count) + "|";
    result += std::to_string(generated_token_count) + "|";
    result += std::to_string(tokenization_ms) + "|";
    result += std::to_string(prompt_processing_ms) + "|";
    result += std::to_string(generation_ms) + "|";
    result += std::to_string(total_ms);
    result += "\x1E";

    return make_utf8_string(env, result);
}

/**
 * Подсчитывает количество токенов в готовом ChatML-запросе.
 *
 * Использует словарь загруженной модели и те же параметры
 * токенизации, что и nativeGenerate.
 *
 * -1 означает ошибку подсчёта.
 */
extern "C"
JNIEXPORT jint JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeTokenCount(
        JNIEnv * env,
        jobject /* thiz */,
        jstring prompt
) {
    if (prompt == nullptr) {
        return -1;
    }

    const char * prompt_chars =
        env->GetStringUTFChars(prompt, nullptr);

    if (prompt_chars == nullptr) {
        return -1;
    }

    const std::string prompt_text(prompt_chars);
    env->ReleaseStringUTFChars(prompt, prompt_chars);

    if (prompt_text.empty() ||
        prompt_text.size() >
            static_cast<size_t>(std::numeric_limits<int32_t>::max())) {
        return -1;
    }

    std::lock_guard<std::mutex> lock(g_model_mutex);

    if (g_model == nullptr || g_context == nullptr) {
        return -1;
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_model);

    if (vocab == nullptr) {
        return -1;
    }

    const int32_t result = llama_tokenize(
        vocab,
        prompt_text.c_str(),
        static_cast<int32_t>(prompt_text.size()),
        nullptr,
        0,
        true,
        true
    );

    if (result == std::numeric_limits<int32_t>::min()) {
        return -1;
    }

    const int64_t token_count = result < 0
        ? -static_cast<int64_t>(result)
        : static_cast<int64_t>(result);

    if (token_count <= 0 ||
        token_count > std::numeric_limits<jint>::max()) {
        return -1;
    }

    return static_cast<jint>(token_count);
}


/**
 * Возвращает размер контекста реально загруженной модели.
 *
 * Источник истины — нативное состояние llama.cpp,
 * а не состояние отдельного Kotlin-объекта.
 */
extern "C"
JNIEXPORT jint JNICALL
Java_app_treatlist_ru_argus_intelligence_LlamaCppEngine_nativeGetContextSize(
        JNIEnv * /* env */,
        jobject /* thiz */
) {
    std::lock_guard<std::mutex> lock(g_model_mutex);

    if (g_model == nullptr || g_context == nullptr) {
        return 0;
    }

    return static_cast<jint>(g_context_size);
}
