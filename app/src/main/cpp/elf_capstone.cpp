#include <jni.h>
#include <capstone.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <cstdio>
#include <cstdint>

#define LOG_TAG "ElfCapstone"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static std::string hexBytes(const uint8_t *code, size_t size) {
    static const char *digits = "0123456789abcdef";
    std::string out;
    out.reserve(size * 3);
    for (size_t i = 0; i < size && i < 16; i++) {
        if (i) out.push_back(' ');
        out.push_back(digits[(code[i] >> 4) & 0xF]);
        out.push_back(digits[code[i] & 0xF]);
    }
    return out;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_decode_app_engine_elf_ElfDisassembler_nativeDisassemble(
        JNIEnv *env, jobject /*thiz*/, jbyteArray data, jint offset, jint length,
        jlong address, jint arch, jint mode, jint maxInstructions) {
    if (data == nullptr || length <= 0 || maxInstructions <= 0) {
        return env->NewObjectArray(0, env->FindClass("java/lang/String"), nullptr);
    }
    jsize dataSize = env->GetArrayLength(data);
    if (offset < 0 || offset >= dataSize) {
        return env->NewObjectArray(0, env->FindClass("java/lang/String"), nullptr);
    }
    jint available = dataSize - offset;
    if (length > available) length = available;

    csh handle;
    cs_arch csArch = arch == 1 ? CS_ARCH_ARM64 : CS_ARCH_ARM;
    cs_mode csMode = CS_MODE_LITTLE_ENDIAN;
    if (mode == 1) csMode = (cs_mode) (csMode | CS_MODE_THUMB);
    if ((mode & 2) != 0) csMode = (cs_mode) (csMode | CS_MODE_V8);

    if (cs_open(csArch, csMode, &handle) != CS_ERR_OK) {
        LOGE("cs_open failed for arch=%d mode=%d", arch, mode);
        jobjectArray empty = env->NewObjectArray(0, env->FindClass("java/lang/String"), nullptr);
        return empty;
    }
    cs_option(handle, CS_OPT_DETAIL, CS_OPT_OFF);

    jbyte *bytes = env->GetByteArrayElements(data, nullptr);
    if (bytes == nullptr) {
        cs_close(&handle);
        return env->NewObjectArray(0, env->FindClass("java/lang/String"), nullptr);
    }

    cs_insn *insn = nullptr;
    size_t count = cs_disasm(handle, (const uint8_t *) (bytes + offset), (size_t) length,
                             (uint64_t) address, (size_t) maxInstructions, &insn);

    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray result = env->NewObjectArray((jsize) count, stringClass, nullptr);
    for (size_t i = 0; i < count; i++) {
        char addr[32];
        snprintf(addr, sizeof(addr), "0x%llx", (unsigned long long) insn[i].address);
        std::string line = std::string(addr) + "\t" + hexBytes(insn[i].bytes, insn[i].size) +
                           "\t" + insn[i].mnemonic + "\t" + insn[i].op_str;
        jstring js = env->NewStringUTF(line.c_str());
        env->SetObjectArrayElement(result, (jsize) i, js);
        env->DeleteLocalRef(js);
    }

    if (insn != nullptr) cs_free(insn, count);
    env->ReleaseByteArrayElements(data, bytes, JNI_ABORT);
    cs_close(&handle);
    return result;
}
