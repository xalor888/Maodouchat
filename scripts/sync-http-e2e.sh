#!/usr/bin/env bash
# Phase 4 统一事件流 /api/v2/sync 与 /api/v2/sync/ack 真实 HTTP 端到端验证脚本。
#
# 流程：
#   1) 复用或构建 server/build/install/maodouchat-server，挑空闲端口并确认未被占用；
#   2) 以 APP_ENV=development + H2 内存库 + SEED_DEMO_USERS=true 启动真服务端；
#   3) 轮询 /health/ready 至 200；
#   4) 跑真实 HTTP 断言（401、登录、409 DEVICE_NOT_READY、libsignal 首设备注册自确认、
#      建会话与事件生产、全量拉取与 pts 严格递增、ack 推进、ack 单调防回退、
#      无 since 续拉与增量验证、conversationId 过滤、跨用户/非群成员隔离、400 非法参数、
#      真实 WebSocket 建连/断开与 PRESENCE 事件及 30s 节流/隔离验证、
#      真实 Bot 创建/入群/发消息 -> GROUP_MESSAGE/MESSAGE 事件与隔离验证、
#      真实 E2EE libsignal 加密 -> POST /api/v2/messages -> MESSAGE 事件/隔离/负向校验、
#      接收侧 GET /api/v2/inbox 拉取 + libsignal 解密回环 + POST /api/v2/inbox/ack、
#      群聊 SENDER_KEY + DATA -> GROUP_MESSAGE 哨兵/隔离/错误 groupRevision 拒绝、
#      同账号多设备注册/签名确认与独立同步游标、
#      群 ≥3 人类成员 O(1) GROUP_MESSAGE 哨兵扇出与接收侧 GroupCipher.decrypt 真解密、
#      同账号多设备（u3:1 与 u3:2）同群独立 SKDM 信封与共享 GROUP_MESSAGE 哨兵）；
#   5) 无论成败清理本次服务端进程、临时目录，失败时输出服务端日志尾部与最后响应体。
#
# 依赖：bash、curl、python3（含 websockets）、java（使用服务端自带 libsignal-client，无新增依赖）。
#
# 用法：
#   bash scripts/sync-http-e2e.sh
#   E2E_PORT=18234 E2E_REBUILD=1 bash scripts/sync-http-e2e.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [[ -n "${E2E_PORT:-}" ]]; then
  PORT="$E2E_PORT"
else
  PORT="$(python3 - <<'PYPORT'
import socket
s = socket.socket()
s.bind(("127.0.0.1", 0))
print(s.getsockname()[1])
s.close()
PYPORT
)"
fi

BASE_URL="http://127.0.0.1:${PORT}"
SERVER_LOG="${E2E_SERVER_LOG:-$ROOT/build/e2e-sync-server.log}"
INSTALL_DIR="$ROOT/server/build/install/maodouchat-server"
SERVER_BIN="$INSTALL_DIR/bin/maodouchat-server"
SERVER_LIB="$INSTALL_DIR/lib/*"
HEALTH_TIMEOUT_POLLS="${E2E_HEALTH_POLLS:-60}"

mkdir -p "$(dirname "$SERVER_LOG")"
TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/maodou-sync-e2e.XXXXXX")"

SERVER_PID=""
WS_PID=""
LAST_METHOD=""
LAST_URL=""
LAST_STATUS=""
LAST_BODY=""
PASSED=0
FAILED=0
SERVER_STARTED=0

cleanup() {
  local exit_code=$?
  set +e
  if [[ "$exit_code" -ne 0 || "$FAILED" -ne 0 ]]; then
    if [[ -n "$LAST_URL" ]]; then
      echo "---- 最后一次 HTTP 响应（诊断） ----" >&2
      echo "${LAST_METHOD} ${LAST_URL} -> HTTP ${LAST_STATUS}" >&2
      echo "${LAST_BODY}" >&2
    fi
    if [[ -f "$SERVER_LOG" ]]; then
      echo "---- 服务端日志尾部（诊断） ----" >&2
      tail -40 "$SERVER_LOG" >&2 || true
    fi
  fi
  if [[ -n "$WS_PID" ]]; then
    kill "$WS_PID" 2>/dev/null || true
  fi
  if [[ -n "$SERVER_PID" ]]; then
    kill "$SERVER_PID" 2>/dev/null || true
    pkill -P "$SERVER_PID" 2>/dev/null || true
  fi
  local holders
  holders="$(lsof -nP -t -iTCP:"$PORT" -sTCP:LISTEN 2>/dev/null || true)"
  if [[ -n "$holders" ]]; then
    # shellcheck disable=SC2086
    kill $holders 2>/dev/null || true
  fi
  if [[ "$SERVER_STARTED" -eq 1 ]]; then
    sleep 1
    local left
    left="$(lsof -nP -t -iTCP:"$PORT" -sTCP:LISTEN 2>/dev/null || true)"
    if [[ -n "$left" ]]; then
      # shellcheck disable=SC2086
      kill -9 $left 2>/dev/null || true
    fi
  fi
  rm -rf "$TMP_DIR"
  echo "[sync-e2e] cleanup 完成（port=${PORT}, temp已清理）"
}
trap cleanup EXIT INT TERM

fail() {
  local msg="$1"
  FAILED=$((FAILED + 1))
  echo "FAIL: ${msg}" >&2
  exit 1
}

pass() {
  local msg="$1"
  PASSED=$((PASSED + 1))
  echo "PASS: ${msg}"
}

http_req() {
  local method="$1"
  local path="$2"
  local token="${3:-}"
  local body="${4:-}"
  local out_file="$TMP_DIR/resp.body"
  local args=(-sS -o "$out_file" -w '%{http_code}' -X "$method")
  if [[ -n "$token" ]]; then
    args+=(-H "Authorization: Bearer ${token}")
  fi
  if [[ -n "$body" ]]; then
    args+=(-H "Content-Type: application/json" --data "$body")
  fi
  LAST_METHOD="$method"
  LAST_URL="${BASE_URL}${path}"
  LAST_STATUS="$(curl "${args[@]}" "$LAST_URL")"
  LAST_BODY="$(cat "$out_file")"
}

json_py() {
  local code="$1"
  shift
  python3 -c "$code" "$LAST_BODY" "$@"
}

assert_status() {
  local expected="$1"
  local label="$2"
  if [[ "$LAST_STATUS" != "$expected" ]]; then
    fail "${label}: 期望 HTTP ${expected}，实际 HTTP ${LAST_STATUS}，body=${LAST_BODY}"
  fi
}

assert_status_2xx() {
  local label="$1"
  if [[ ! "$LAST_STATUS" =~ ^2[0-9][0-9]$ ]]; then
    fail "${label}: 期望 HTTP 2xx，实际 HTTP ${LAST_STATUS}，body=${LAST_BODY}"
  fi
}

assert_status_4xx() {
  local label="$1"
  if [[ ! "$LAST_STATUS" =~ ^4[0-9][0-9]$ ]]; then
    fail "${label}: 期望 HTTP 4xx，实际 HTTP ${LAST_STATUS}，body=${LAST_BODY}"
  fi
}

# 生成合法 Signal 密钥包 JSON（使用服务端自带 libsignal-client，零额外依赖）
write_keygen_java() {
  cat >"$TMP_DIR/GenKeys.java" <<'JAVA'
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.ThreadLocalRandom;
import org.signal.libsignal.protocol.IdentityKey;
import org.signal.libsignal.protocol.IdentityKeyPair;
import org.signal.libsignal.protocol.ecc.Curve;
import org.signal.libsignal.protocol.ecc.ECKeyPair;
import org.signal.libsignal.protocol.state.PreKeyRecord;
import org.signal.libsignal.protocol.state.SignedPreKeyRecord;

public class GenKeys {
    public static void main(String[] args) throws Exception {
        int deviceId = Integer.parseInt(args[0]);
        String deviceName = args[1];
        int registrationId = ThreadLocalRandom.current().nextInt(1, 16381);
        ECKeyPair ik = Curve.generateKeyPair();
        ECKeyPair spk = Curve.generateKeyPair();
        byte[] sig = Curve.calculateSignature(ik.getPrivateKey(), spk.getPublicKey().serialize());
        Base64.Encoder enc = Base64.getEncoder();
        StringBuilder state = new StringBuilder();
        IdentityKeyPair ikPair = new IdentityKeyPair(new IdentityKey(ik.getPublicKey()), ik.getPrivateKey());
        SignedPreKeyRecord spkRec = new SignedPreKeyRecord(1, System.currentTimeMillis(), spk, sig);
        state.append(registrationId).append("\n");
        state.append(enc.encodeToString(ikPair.serialize())).append("\n");
        state.append(enc.encodeToString(spkRec.serialize())).append("\n");
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"registrationId\":").append(registrationId).append(",");
        sb.append("\"deviceId\":").append(deviceId).append(",");
        sb.append("\"deviceName\":\"").append(deviceName).append("\",");
        sb.append("\"identityKey\":\"").append(enc.encodeToString(ik.getPublicKey().serialize())).append("\",");
        sb.append("\"signedPreKeyId\":1,");
        sb.append("\"signedPreKey\":\"").append(enc.encodeToString(spk.getPublicKey().serialize())).append("\",");
        sb.append("\"signedPreKeySignature\":\"").append(enc.encodeToString(sig)).append("\",");
        sb.append("\"preKeys\":[");
        for (int i = 1; i <= 12; i++) {
            if (i > 1) sb.append(",");
            ECKeyPair pk = Curve.generateKeyPair();
            PreKeyRecord pkRec = new PreKeyRecord(i, pk);
            state.append(enc.encodeToString(pkRec.serialize())).append("\n");
            sb.append("{\"keyId\":").append(i).append(",\"publicKey\":\"")
              .append(enc.encodeToString(pk.getPublicKey().serialize())).append("\"}");
        }
        sb.append("]}");
        if (args.length >= 3 && !args[2].isEmpty()) {
            Files.writeString(Path.of(args[2]), state.toString(), StandardCharsets.UTF_8);
        }
        System.out.println(sb.toString());
    }
}
JAVA
}

# 使用 libsignal-client 建立会话并加密一条文本（供步骤 16a 使用，零额外依赖）
write_encrypt_java() {
  cat >"$TMP_DIR/EncryptMsg.java" <<'JAVA'
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.signal.libsignal.protocol.IdentityKey;
import org.signal.libsignal.protocol.IdentityKeyPair;
import org.signal.libsignal.protocol.SessionBuilder;
import org.signal.libsignal.protocol.SessionCipher;
import org.signal.libsignal.protocol.SignalProtocolAddress;
import org.signal.libsignal.protocol.ecc.Curve;
import org.signal.libsignal.protocol.ecc.ECPublicKey;
import org.signal.libsignal.protocol.message.CiphertextMessage;
import org.signal.libsignal.protocol.state.PreKeyBundle;
import org.signal.libsignal.protocol.state.impl.InMemorySignalProtocolStore;

public class EncryptMsg {
    public static void main(String[] args) throws Exception {
        Base64.Decoder dec = Base64.getDecoder();
        Base64.Encoder enc = Base64.getEncoder();

        List<String> senderLines = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
        int senderRegId = Integer.parseInt(senderLines.get(0).trim());
        IdentityKeyPair senderIkPair = new IdentityKeyPair(dec.decode(senderLines.get(1).trim()));

        String recipientUserId = args[1];
        int regId = Integer.parseInt(args[2]);
        int deviceId = Integer.parseInt(args[3]);
        IdentityKey identityKey = new IdentityKey(dec.decode(args[4]), 0);
        int signedPreKeyId = Integer.parseInt(args[5]);
        ECPublicKey signedPreKey = Curve.decodePoint(dec.decode(args[6]), 0);
        byte[] signedPreKeySig = dec.decode(args[7]);

        int preKeyId = PreKeyBundle.NULL_PRE_KEY_ID;
        ECPublicKey preKey = null;
        if (!args[8].isEmpty() && !"null".equals(args[8]) && !args[9].isEmpty() && !"null".equals(args[9])) {
            preKeyId = Integer.parseInt(args[8]);
            preKey = Curve.decodePoint(dec.decode(args[9]), 0);
        }
        String plaintext = args[10];

        InMemorySignalProtocolStore store = new InMemorySignalProtocolStore(senderIkPair, senderRegId);
        SignalProtocolAddress address = new SignalProtocolAddress(recipientUserId, deviceId);
        PreKeyBundle bundle = new PreKeyBundle(
            regId, deviceId, preKeyId, preKey,
            signedPreKeyId, signedPreKey, signedPreKeySig, identityKey
        );
        new SessionBuilder(store, address).process(bundle);
        CiphertextMessage ct = new SessionCipher(store, address)
            .encrypt(plaintext.getBytes(StandardCharsets.UTF_8));
        String ctType;
        if (ct.getType() == CiphertextMessage.PREKEY_TYPE) {
            ctType = "PREKEY";
        } else if (ct.getType() == CiphertextMessage.WHISPER_TYPE) {
            ctType = "SIGNAL";
        } else {
            throw new IllegalStateException("Unexpected ciphertext type: " + ct.getType());
        }
        byte[] serialized = ct.serialize();
        System.out.println("{\"ciphertextType\":\"" + ctType + "\",\"ciphertext\":\"" + enc.encodeToString(serialized) + "\",\"rawType\":" + ct.getType() + ",\"ciphertextBytes\":" + serialized.length + "}");
    }
}
JAVA
}

# 使用 libsignal-client 用接收者私钥 + preKey/signedPreKey 解密一条消息（供步骤 17b 使用）
write_decrypt_java() {
  cat >"$TMP_DIR/DecryptMsg.java" <<'JAVA'
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.signal.libsignal.protocol.IdentityKeyPair;
import org.signal.libsignal.protocol.SessionCipher;
import org.signal.libsignal.protocol.SignalProtocolAddress;
import org.signal.libsignal.protocol.message.PreKeySignalMessage;
import org.signal.libsignal.protocol.message.SignalMessage;
import org.signal.libsignal.protocol.state.PreKeyRecord;
import org.signal.libsignal.protocol.state.SignedPreKeyRecord;
import org.signal.libsignal.protocol.state.impl.InMemorySignalProtocolStore;

public class DecryptMsg {
    private static String jsonStr(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append("\"");
        return sb.toString();
    }

    public static void main(String[] args) throws Exception {
        Base64.Decoder dec = Base64.getDecoder();
        List<String> lines = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
        int regId = Integer.parseInt(lines.get(0).trim());
        IdentityKeyPair ikPair = new IdentityKeyPair(dec.decode(lines.get(1).trim()));
        SignedPreKeyRecord spkRec = new SignedPreKeyRecord(dec.decode(lines.get(2).trim()));

        InMemorySignalProtocolStore store = new InMemorySignalProtocolStore(ikPair, regId);
        store.storeSignedPreKey(spkRec.getId(), spkRec);
        for (int i = 3; i < lines.size(); i++) {
            String l = lines.get(i).trim();
            if (l.isEmpty()) continue;
            PreKeyRecord pkRec = new PreKeyRecord(dec.decode(l));
            store.storePreKey(pkRec.getId(), pkRec);
        }

        String senderUserId = args[1];
        int senderDeviceId = Integer.parseInt(args[2]);
        String ctType = args[3];
        byte[] ctBytes = dec.decode(args[4]);

        SignalProtocolAddress senderAddr = new SignalProtocolAddress(senderUserId, senderDeviceId);
        SessionCipher cipher = new SessionCipher(store, senderAddr);
        byte[] ptBytes;
        String preKeyIdUsed = "null";
        int signedPreKeyIdUsed = -1;
        if ("PREKEY".equals(ctType)) {
            PreKeySignalMessage msg = new PreKeySignalMessage(ctBytes);
            preKeyIdUsed = msg.getPreKeyId().map(Object::toString).orElse("null");
            signedPreKeyIdUsed = msg.getSignedPreKeyId();
            ptBytes = cipher.decrypt(msg);
        } else if ("SIGNAL".equals(ctType)) {
            ptBytes = cipher.decrypt(new SignalMessage(ctBytes));
        } else {
            throw new IllegalArgumentException("Unsupported ciphertextType: " + ctType);
        }
        String plaintext = new String(ptBytes, StandardCharsets.UTF_8);
        System.out.println("{\"plaintext\":" + jsonStr(plaintext) + ",\"plaintextBytes\":" + ptBytes.length + ",\"preKeyIdUsed\":" + preKeyIdUsed + ",\"signedPreKeyIdUsed\":" + signedPreKeyIdUsed + "}");
    }
}
JAVA
}

# 使用 libsignal-client 生成真实 SenderKeyDistributionMessage（PREKEY 封装）与群数据密文（SENDER_KEY，供步骤 18a 使用）
write_group_encrypt_java() {
  cat >"$TMP_DIR/GroupEncrypt.java" <<'JAVA'
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.signal.libsignal.protocol.IdentityKey;
import org.signal.libsignal.protocol.IdentityKeyPair;
import org.signal.libsignal.protocol.SessionBuilder;
import org.signal.libsignal.protocol.SessionCipher;
import org.signal.libsignal.protocol.SignalProtocolAddress;
import org.signal.libsignal.protocol.ecc.Curve;
import org.signal.libsignal.protocol.ecc.ECPublicKey;
import org.signal.libsignal.protocol.groups.GroupCipher;
import org.signal.libsignal.protocol.groups.GroupSessionBuilder;
import org.signal.libsignal.protocol.message.CiphertextMessage;
import org.signal.libsignal.protocol.message.SenderKeyDistributionMessage;
import org.signal.libsignal.protocol.state.PreKeyBundle;
import org.signal.libsignal.protocol.state.impl.InMemorySignalProtocolStore;

public class GroupEncrypt {
    public static void main(String[] args) throws Exception {
        Base64.Decoder dec = Base64.getDecoder();
        Base64.Encoder enc = Base64.getEncoder();

        List<String> senderLines = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
        int senderRegId = Integer.parseInt(senderLines.get(0).trim());
        IdentityKeyPair senderIkPair = new IdentityKeyPair(dec.decode(senderLines.get(1).trim()));
        String senderUserId = args[1];
        int senderDeviceId = Integer.parseInt(args[2]);

        String recipientUserId = args[3];
        int regId = Integer.parseInt(args[4]);
        int deviceId = Integer.parseInt(args[5]);
        IdentityKey identityKey = new IdentityKey(dec.decode(args[6]), 0);
        int signedPreKeyId = Integer.parseInt(args[7]);
        ECPublicKey signedPreKey = Curve.decodePoint(dec.decode(args[8]), 0);
        byte[] signedPreKeySig = dec.decode(args[9]);
        int preKeyId = PreKeyBundle.NULL_PRE_KEY_ID;
        ECPublicKey preKey = null;
        if (!args[10].isEmpty() && !"null".equals(args[10]) && !args[11].isEmpty() && !"null".equals(args[11])) {
            preKeyId = Integer.parseInt(args[10]);
            preKey = Curve.decodePoint(dec.decode(args[11]), 0);
        }
        String plaintext = args[12];

        InMemorySignalProtocolStore store = new InMemorySignalProtocolStore(senderIkPair, senderRegId);
        SignalProtocolAddress selfAddr = new SignalProtocolAddress(senderUserId, senderDeviceId);
        SignalProtocolAddress recAddr = new SignalProtocolAddress(recipientUserId, deviceId);
        UUID distributionId = UUID.randomUUID();

        SenderKeyDistributionMessage skdm = new GroupSessionBuilder(store).create(selfAddr, distributionId);
        byte[] skdmBytes = skdm.serialize();

        PreKeyBundle bundle = new PreKeyBundle(
            regId, deviceId, preKeyId, preKey,
            signedPreKeyId, signedPreKey, signedPreKeySig, identityKey
        );
        new SessionBuilder(store, recAddr).process(bundle);
        CiphertextMessage skdmCt = new SessionCipher(store, recAddr).encrypt(skdmBytes);
        String skdmCtType = skdmCt.getType() == CiphertextMessage.PREKEY_TYPE ? "PREKEY" : "SIGNAL";
        byte[] skdmCtBytes = skdmCt.serialize();

        CiphertextMessage grpCt = new GroupCipher(store, selfAddr).encrypt(
            distributionId, plaintext.getBytes(StandardCharsets.UTF_8)
        );
        byte[] grpCtBytes = grpCt.serialize();
        if (grpCt.getType() != CiphertextMessage.SENDERKEY_TYPE) {
            throw new IllegalStateException("Unexpected group ciphertext type: " + grpCt.getType());
        }

        System.out.println(
            "{\"distributionId\":\"" + distributionId + "\"," +
            "\"skdmRawBytes\":" + skdmBytes.length + "," +
            "\"skdmCiphertextType\":\"" + skdmCtType + "\"," +
            "\"skdmCiphertext\":\"" + enc.encodeToString(skdmCtBytes) + "\"," +
            "\"skdmCiphertextBytes\":" + skdmCtBytes.length + "," +
            "\"groupCiphertextType\":\"SENDER_KEY\"," +
            "\"groupRawType\":" + grpCt.getType() + "," +
            "\"groupCiphertext\":\"" + enc.encodeToString(grpCtBytes) + "\"," +
            "\"groupCiphertextBytes\":" + grpCtBytes.length + "}"
        );
    }
}
JAVA
}

# 使用已确认设备的 libsignal 身份私钥签发新设备确认证明（供步骤 19b 使用，契约见 DeviceRegistryConfirmation.kt）
write_confirm_device_java() {
  cat >"$TMP_DIR/ConfirmDeviceSign.java" <<'JAVA'
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.signal.libsignal.protocol.IdentityKeyPair;
import org.signal.libsignal.protocol.ecc.Curve;

public class ConfirmDeviceSign {
    public static void main(String[] args) throws Exception {
        Base64.Decoder dec = Base64.getDecoder();
        Base64.Encoder enc = Base64.getEncoder();

        List<String> approverLines = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
        IdentityKeyPair approverIk = new IdentityKeyPair(dec.decode(approverLines.get(1).trim()));

        List<String> targetLines = Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8);
        IdentityKeyPair targetIk = new IdentityKeyPair(dec.decode(targetLines.get(1).trim()));
        String targetIdentityKeyB64 = enc.encodeToString(targetIk.getPublicKey().serialize());

        String userId = args[2];
        int approverDeviceId = Integer.parseInt(args[3]);
        int targetDeviceId = Integer.parseInt(args[4]);

        String payload = "maodouchat-device-confirm:v1\n"
            + userId + "\n"
            + approverDeviceId + "\n"
            + targetDeviceId + "\n"
            + targetIdentityKeyB64;
        byte[] sig = Curve.calculateSignature(
            approverIk.getPrivateKey(),
            payload.getBytes(StandardCharsets.UTF_8)
        );
        System.out.println(
            "{\"approverDeviceId\":" + approverDeviceId +
            ",\"signature\":\"" + enc.encodeToString(sig) + "\"}"
        );
    }
}
JAVA
}

# 使用 libsignal-client 为群内多目标设备生成同一份 SenderKeyDistributionMessage（各自 PREKEY 封装）与 1 份群 DATA 密文（供步骤 20b 使用）
write_group_encrypt_multi_java() {
  cat >"$TMP_DIR/GroupEncryptMulti.java" <<'JAVA'
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.signal.libsignal.protocol.IdentityKey;
import org.signal.libsignal.protocol.IdentityKeyPair;
import org.signal.libsignal.protocol.SessionBuilder;
import org.signal.libsignal.protocol.SessionCipher;
import org.signal.libsignal.protocol.SignalProtocolAddress;
import org.signal.libsignal.protocol.ecc.Curve;
import org.signal.libsignal.protocol.ecc.ECPublicKey;
import org.signal.libsignal.protocol.groups.GroupCipher;
import org.signal.libsignal.protocol.groups.GroupSessionBuilder;
import org.signal.libsignal.protocol.message.CiphertextMessage;
import org.signal.libsignal.protocol.message.SenderKeyDistributionMessage;
import org.signal.libsignal.protocol.state.PreKeyBundle;
import org.signal.libsignal.protocol.state.impl.InMemorySignalProtocolStore;

public class GroupEncryptMulti {
    private static String jsonStr(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append("\"");
        return sb.toString();
    }

    public static void main(String[] args) throws Exception {
        Base64.Decoder dec = Base64.getDecoder();
        Base64.Encoder enc = Base64.getEncoder();

        List<String> senderLines = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
        int senderRegId = Integer.parseInt(senderLines.get(0).trim());
        IdentityKeyPair senderIkPair = new IdentityKeyPair(dec.decode(senderLines.get(1).trim()));
        String senderUserId = args[1];
        int senderDeviceId = Integer.parseInt(args[2]);
        String plaintext = args[3];
        List<String> recipientLines = Files.readAllLines(Path.of(args[4]), StandardCharsets.UTF_8);

        InMemorySignalProtocolStore store = new InMemorySignalProtocolStore(senderIkPair, senderRegId);
        SignalProtocolAddress selfAddr = new SignalProtocolAddress(senderUserId, senderDeviceId);
        UUID distributionId = UUID.randomUUID();

        SenderKeyDistributionMessage skdm = new GroupSessionBuilder(store).create(selfAddr, distributionId);
        byte[] skdmBytes = skdm.serialize();

        StringBuilder skdmEnvs = new StringBuilder("[");
        boolean first = true;
        for (String line : recipientLines) {
            if (line.trim().isEmpty()) continue;
            String[] f = line.split("\t", -1);
            String recUserId = f[0];
            int regId = Integer.parseInt(f[1]);
            int recDeviceId = Integer.parseInt(f[2]);
            IdentityKey identityKey = new IdentityKey(dec.decode(f[3]), 0);
            int signedPreKeyId = Integer.parseInt(f[4]);
            ECPublicKey signedPreKey = Curve.decodePoint(dec.decode(f[5]), 0);
            byte[] signedPreKeySig = dec.decode(f[6]);
            int preKeyId = PreKeyBundle.NULL_PRE_KEY_ID;
            ECPublicKey preKey = null;
            if (!f[7].isEmpty() && !"null".equals(f[7]) && !f[8].isEmpty() && !"null".equals(f[8])) {
                preKeyId = Integer.parseInt(f[7]);
                preKey = Curve.decodePoint(dec.decode(f[8]), 0);
            }

            SignalProtocolAddress recAddr = new SignalProtocolAddress(recUserId, recDeviceId);
            PreKeyBundle bundle = new PreKeyBundle(
                regId, recDeviceId, preKeyId, preKey,
                signedPreKeyId, signedPreKey, signedPreKeySig, identityKey
            );
            new SessionBuilder(store, recAddr).process(bundle);
            CiphertextMessage skdmCt = new SessionCipher(store, recAddr).encrypt(skdmBytes);
            String skdmCtType;
            if (skdmCt.getType() == CiphertextMessage.PREKEY_TYPE) {
                skdmCtType = "PREKEY";
            } else if (skdmCt.getType() == CiphertextMessage.WHISPER_TYPE) {
                skdmCtType = "SIGNAL";
            } else {
                throw new IllegalStateException("Unexpected SKDM ciphertext type: " + skdmCt.getType());
            }
            byte[] skdmCtBytes = skdmCt.serialize();
            if (!first) skdmEnvs.append(",");
            first = false;
            skdmEnvs.append("{")
                .append("\"recipientUserId\":").append(jsonStr(recUserId)).append(",")
                .append("\"recipientDeviceId\":").append(recDeviceId).append(",")
                .append("\"ciphertextType\":").append(jsonStr(skdmCtType)).append(",")
                .append("\"ciphertext\":").append(jsonStr(enc.encodeToString(skdmCtBytes))).append(",")
                .append("\"ciphertextBytes\":").append(skdmCtBytes.length)
                .append("}");
        }
        skdmEnvs.append("]");

        CiphertextMessage grpCt = new GroupCipher(store, selfAddr).encrypt(
            distributionId, plaintext.getBytes(StandardCharsets.UTF_8)
        );
        byte[] grpCtBytes = grpCt.serialize();
        if (grpCt.getType() != CiphertextMessage.SENDERKEY_TYPE) {
            throw new IllegalStateException("Unexpected group ciphertext type: " + grpCt.getType());
        }

        System.out.println(
            "{\"distributionId\":" + jsonStr(distributionId.toString()) + "," +
            "\"skdmRawBytes\":" + skdmBytes.length + "," +
            "\"skdmEnvelopes\":" + skdmEnvs + "," +
            "\"groupCiphertextType\":\"SENDER_KEY\"," +
            "\"groupRawType\":" + grpCt.getType() + "," +
            "\"groupCiphertext\":" + jsonStr(enc.encodeToString(grpCtBytes)) + "," +
            "\"groupCiphertextBytes\":" + grpCtBytes.length + "}"
        );
    }
}
JAVA
}

# 使用 libsignal-client 接收侧解密 SKDM（PREKEY/SIGNAL）-> GroupSessionBuilder.process -> GroupCipher.decrypt（供步骤 20d/20e 使用）
write_group_decrypt_java() {
  cat >"$TMP_DIR/GroupDecrypt.java" <<'JAVA'
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.signal.libsignal.protocol.IdentityKeyPair;
import org.signal.libsignal.protocol.SessionCipher;
import org.signal.libsignal.protocol.SignalProtocolAddress;
import org.signal.libsignal.protocol.groups.GroupCipher;
import org.signal.libsignal.protocol.groups.GroupSessionBuilder;
import org.signal.libsignal.protocol.message.PreKeySignalMessage;
import org.signal.libsignal.protocol.message.SenderKeyDistributionMessage;
import org.signal.libsignal.protocol.message.SignalMessage;
import org.signal.libsignal.protocol.state.PreKeyRecord;
import org.signal.libsignal.protocol.state.SignedPreKeyRecord;
import org.signal.libsignal.protocol.state.impl.InMemorySignalProtocolStore;

public class GroupDecrypt {
    private static String jsonStr(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append("\"");
        return sb.toString();
    }

    public static void main(String[] args) throws Exception {
        Base64.Decoder dec = Base64.getDecoder();
        List<String> lines = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
        int regId = Integer.parseInt(lines.get(0).trim());
        IdentityKeyPair ikPair = new IdentityKeyPair(dec.decode(lines.get(1).trim()));
        SignedPreKeyRecord spkRec = new SignedPreKeyRecord(dec.decode(lines.get(2).trim()));

        InMemorySignalProtocolStore store = new InMemorySignalProtocolStore(ikPair, regId);
        store.storeSignedPreKey(spkRec.getId(), spkRec);
        for (int i = 3; i < lines.size(); i++) {
            String l = lines.get(i).trim();
            if (l.isEmpty()) continue;
            PreKeyRecord pkRec = new PreKeyRecord(dec.decode(l));
            store.storePreKey(pkRec.getId(), pkRec);
        }

        String senderUserId = args[1];
        int senderDeviceId = Integer.parseInt(args[2]);
        String skdmCtType = args[3];
        byte[] skdmCtBytes = dec.decode(args[4]);
        byte[] groupCtBytes = dec.decode(args[5]);

        SignalProtocolAddress senderAddr = new SignalProtocolAddress(senderUserId, senderDeviceId);
        SessionCipher sessionCipher = new SessionCipher(store, senderAddr);
        byte[] skdmBytes;
        String preKeyIdUsed = "null";
        int signedPreKeyIdUsed = -1;
        if ("PREKEY".equals(skdmCtType)) {
            PreKeySignalMessage msg = new PreKeySignalMessage(skdmCtBytes);
            preKeyIdUsed = msg.getPreKeyId().map(Object::toString).orElse("null");
            signedPreKeyIdUsed = msg.getSignedPreKeyId();
            skdmBytes = sessionCipher.decrypt(msg);
        } else if ("SIGNAL".equals(skdmCtType)) {
            skdmBytes = sessionCipher.decrypt(new SignalMessage(skdmCtBytes));
        } else {
            throw new IllegalArgumentException("Unsupported SKDM ciphertextType: " + skdmCtType);
        }

        SenderKeyDistributionMessage skdm = new SenderKeyDistributionMessage(skdmBytes);
        new GroupSessionBuilder(store).process(senderAddr, skdm);

        byte[] ptBytes = new GroupCipher(store, senderAddr).decrypt(groupCtBytes);
        String plaintext = new String(ptBytes, StandardCharsets.UTF_8);

        System.out.println(
            "{\"distributionId\":" + jsonStr(skdm.getDistributionId().toString()) + "," +
            "\"skdmRawBytes\":" + skdmBytes.length + "," +
            "\"preKeyIdUsed\":" + preKeyIdUsed + "," +
            "\"signedPreKeyIdUsed\":" + signedPreKeyIdUsed + "," +
            "\"plaintext\":" + jsonStr(plaintext) + "," +
            "\"plaintextBytes\":" + ptBytes.length + "}"
        );
    }
}
JAVA
}

if [[ "${E2E_REBUILD:-0}" == "1" || ! -x "$SERVER_BIN" ]]; then
  echo "[sync-e2e] 构建 installDist..."
  (cd "$ROOT/server" && ../gradlew installDist --no-daemon --console=plain)
fi

if lsof -nP -iTCP:"$PORT" -sTCP:LISTEN >/dev/null 2>&1; then
  echo "[sync-e2e] FAIL: 端口 $PORT 已被占用，拒绝在旧进程上跑" >&2
  exit 3
fi

echo "[sync-e2e] 启动真服务端 port=${PORT} db=h2:mem log=${SERVER_LOG}"
APP_ENV=development \
HOST=127.0.0.1 \
PORT="$PORT" \
JWT_SECRET=e2e-sync-secret-12345678901234567890 \
DATABASE_URL="jdbc:h2:mem:sync-http-e2e-${PORT};DB_CLOSE_DELAY=-1" \
DATABASE_DRIVER=org.h2.Driver \
DATABASE_USER="" \
DATABASE_PASSWORD="" \
SEED_DEMO_USERS=true \
AUTH_RATE_LIMIT_PER_MINUTE=100 \
MASTER_ADMINS=u1 \
SMTP_HOST="" \
  "$SERVER_BIN" >"$SERVER_LOG" 2>&1 &
SERVER_PID=$!
SERVER_STARTED=1

ready=0
for i in $(seq 1 "$HEALTH_TIMEOUT_POLLS"); do
  code="$(curl -s -o /dev/null -w '%{http_code}' "${BASE_URL}/health/ready" 2>/dev/null || true)"
  if [[ "$code" == "200" ]]; then
    pass "1. /health/ready -> 200 (poll #${i}, port=${PORT})"
    ready=1
    break
  fi
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then
    echo "[sync-e2e] 服务端进程已退出，放弃等待" >&2
    break
  fi
  sleep 1
done

if [[ "$ready" != "1" ]]; then
  fail "1. 服务端未在 ${HEALTH_TIMEOUT_POLLS}s 内就绪"
fi

# 2. 未鉴权防护 -> 401
http_req GET "/api/v2/sync"
assert_status 401 "2a. 未鉴权 GET /api/v2/sync"
http_req POST "/api/v2/sync/ack" "" '{"pts":1}'
assert_status 401 "2b. 未鉴权 POST /api/v2/sync/ack"
pass "2. 未鉴权 GET /api/v2/sync 与 POST /api/v2/sync/ack 均返回 401"

# 3. 种子用户登录（u1 / u2 / u3）
login_user() {
  local email="$1"
  local label="$2"
  http_req POST "/api/auth/login" "" "{\"email\":\"${email}\",\"password\":\"password123\"}"
  assert_status 200 "登录 ${label} (${email})"
  json_py '
import json, sys
d = json.loads(sys.argv[1])
tok = d.get("token", "")
uid = d.get("userId", "")
assert tok, f"missing token: {d}"
print(tok)
'
}

U1_TOKEN="$(login_user "alex@example.com" "u1")"
U2_TOKEN="$(login_user "alice@example.com" "u2")"
U3_TOKEN="$(login_user "bob@example.com" "u3")"
pass "3. u1/u2/u3 登录 POST /api/auth/login -> 200 并取得非空 token"

# 4. 未绑定已确认设备 -> 409 DEVICE_NOT_READY
http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
assert_status 409 "4a. 未绑定设备 GET /api/v2/sync"
CODE_GET="$(json_py 'import json,sys; print(json.loads(sys.argv[1]).get("code",""))')"
[[ "$CODE_GET" == "DEVICE_NOT_READY" ]] || fail "4a. 期望 code=DEVICE_NOT_READY，实际 ${LAST_BODY}"
UNBOUND_GET_BODY="$LAST_BODY"

http_req POST "/api/v2/sync/ack" "$U1_TOKEN" '{"pts":1}'
assert_status 409 "4b. 未绑定设备 POST /api/v2/sync/ack"
CODE_ACK="$(json_py 'import json,sys; print(json.loads(sys.argv[1]).get("code",""))')"
[[ "$CODE_ACK" == "DEVICE_NOT_READY" ]] || fail "4b. 期望 code=DEVICE_NOT_READY，实际 ${LAST_BODY}"
pass "4. 未绑定设备门控 -> 409 DEVICE_NOT_READY (${UNBOUND_GET_BODY})"

# 5. 注册并自确认首设备（POST /api/keys/upload）
write_keygen_java
upload_device_keys() {
  local token="$1"
  local label="$2"
  local device_id="${3:-1}"
  local state_file="${4:-$TMP_DIR/${label}_identity.txt}"
  local step_label="${5:-5. 上传密钥包并自确认首设备 (${label})}"
  local device_name="sync-e2e-${label}"
  if [[ "$device_id" -ne 1 ]]; then
    device_name="sync-e2e-${label}-dev${device_id}"
  fi
  local payload
  payload="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/GenKeys.java" "$device_id" "$device_name" "$state_file")"
  http_req POST "/api/keys/upload" "$token" "$payload"
  assert_status 200 "$step_label"
}

upload_device_keys "$U1_TOKEN" "u1"
upload_device_keys "$U2_TOKEN" "u2"
upload_device_keys "$U3_TOKEN" "u3"
pass "5. u1/u2/u3 通过 POST /api/keys/upload 注册首设备并自确认 -> 200"

# 6. 创建会话并制造跨会话的真实 CONVERSATION 事件
http_req POST "/api/chats" "$U1_TOKEN" '{"participantIds":["u2"]}'
assert_status 201 "6a. 创建私聊 chat1 (u1 <-> u2)"
CHAT1_ID="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["id"])')"

http_req POST "/api/chats" "$U1_TOKEN" '{"participantIds":["u3"]}'
assert_status 201 "6b. 创建私聊 chat2 (u1 <-> u3)"
CHAT2_ID="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["id"])')"

http_req POST "/api/chats" "$U1_TOKEN" '{"participantIds":["u1"],"isGroup":true,"groupName":"sync-e2e-group"}'
assert_status 201 "6c. 创建群聊 grp1 (owner=u1)"
GRP1_ID="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["id"])')"

# 6d. 新会话本身必须进统一事件流（payloadRef=created），否则离线对方永远学不到这个会话
http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
assert_status 200 "6d. 建会话后立即查询 GET /api/v2/sync"
AFTER_CREATE_BODY="$LAST_BODY"
AFTER_CREATE_COUNT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1, chat2, grp1 = sys.argv[2], sys.argv[3], sys.argv[4]
events = d["events"]
assert len(events) == 3, f"expected 3 created events (chat1/chat2/grp1), got {d}"
assert all(e.get("payloadRef") == "created" for e in events), f"expected payloadRef=created, got {d}"
cids = {e.get("conversationId") for e in events}
for target in (chat1, chat2, grp1):
    assert target in cids, f"missing created event for {target}: {cids}"
print(len(events))
' "$CHAT1_ID" "$CHAT2_ID" "$GRP1_ID")"
echo "INFO: 建会话后 created 事件 body=${AFTER_CREATE_BODY}"
pass "6d. 新会话进统一事件流：3 条 payloadRef=created 事件（chat1/chat2/grp1）"

# 通过真实会话变更接口制造事件：
# E1: chat1 u1 专属置顶（仅 u1 可见）
http_req PUT "/api/chats/${CHAT1_ID}/settings" "$U1_TOKEN" '{"pinned":true}'
assert_status 200 "6e. chat1 settings pinned=true"

# E2: chat1 阅后即焚（u1 & u2 均可见）
http_req PUT "/api/chats/${CHAT1_ID}/disappearing-messages" "$U1_TOKEN" '{"seconds":60}'
assert_status 200 "6f. chat1 disappearing-messages seconds=60"

# E3: chat2 u1 专属免打扰（仅 u1 可见）
http_req PUT "/api/chats/${CHAT2_ID}/settings" "$U1_TOKEN" '{"notificationsMuted":true}'
assert_status 200 "6g. chat2 settings notificationsMuted=true"

# E4: grp1 群改名（群哨兵 user_id="*"，仅群成员可见）
http_req PUT "/api/chats/${GRP1_ID}/name" "$U1_TOKEN" '{"groupName":"sync-e2e-group-renamed"}'
assert_status 200 "6h. grp1 rename"
pass "6. 创建会话并触发 4 次会话变更产生 CONVERSATION 事件 (chat1=${CHAT1_ID}, chat2=${CHAT2_ID}, grp1=${GRP1_ID})"

# 7. GET /api/v2/sync?since=0&limit=50 -> 200，非空，pts 严格递增
http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
assert_status 200 "7. u1 GET /api/v2/sync?since=0&limit=50"
SYNC_ALL_BODY="$LAST_BODY"
SYNC_STATS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1, chat2, grp1 = sys.argv[2], sys.argv[3], sys.argv[4]
events = d["events"]
assert len(events) >= 4, f"expected >=4 events, got {len(events)}: {d}"
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"pts not strictly ascending: {pts_list}"
cids = {e.get("conversationId") for e in events}
for target in (chat1, chat2, grp1):
    assert target in cids, f"missing conversationId {target} in {cids}"
next_pts = d["nextPts"]
has_more = str(d["hasMore"]).lower()
print(f"{len(events)} {pts_list[0]} {pts_list[-1]} {next_pts} {has_more}")
' "$CHAT1_ID" "$CHAT2_ID" "$GRP1_ID")"
read -r EV_COUNT MIN_PTS MAX_PTS NEXT_PTS HAS_MORE <<<"$SYNC_STATS"
echo "INFO: sync_all=${SYNC_ALL_BODY}"
pass "7. GET /api/v2/sync?since=0&limit=50 -> 200, count=${EV_COUNT}, pts=[${MIN_PTS}..${MAX_PTS}] 严格递增, nextPts=${NEXT_PTS}, hasMore=${HAS_MORE}"

# 7b. 分页验证（limit=2 -> hasMore=true，按 nextPts 续拉不重不漏）
http_req GET "/api/v2/sync?since=0&limit=2" "$U1_TOKEN"
assert_status 200 "7b. u1 GET /api/v2/sync?since=0&limit=2"
PAGE1_BODY="$LAST_BODY"
PAGE1_NEXT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
assert len(d["events"]) == 2, f"expected 2 events in page1, got {d}"
assert d["hasMore"] is True, f"expected hasMore=true in page1, got {d}"
assert d["nextPts"] == d["events"][-1]["pts"], f"expected nextPts == last event pts, got {d}"
print(d["nextPts"])
')"
http_req GET "/api/v2/sync?since=${PAGE1_NEXT}&limit=2" "$U1_TOKEN"
assert_status 200 "7b. u1 GET /api/v2/sync?since=${PAGE1_NEXT}&limit=2"
PAGE2_BODY="$LAST_BODY"
python3 - "$SYNC_ALL_BODY" "$PAGE1_BODY" "$PAGE2_BODY" <<'PY'
import json, sys
all_pts = [e["pts"] for e in json.loads(sys.argv[1])["events"]]
p1 = json.loads(sys.argv[2])
p2 = json.loads(sys.argv[3])
joined = [e["pts"] for e in p1["events"]] + [e["pts"] for e in p2["events"]]
assert joined == all_pts[:len(joined)], f"pagination mismatch: joined={joined} all={all_pts}"
PY
echo "INFO: page1=${PAGE1_BODY}"
echo "INFO: page2=${PAGE2_BODY}"
pass "7b. 分页校验通过 (limit=2): page1 hasMore=true nextPts=${PAGE1_NEXT}，两页拼接无重无漏"

# 8. POST /api/v2/sync/ack {pts: <max>} -> 200，游标等于 <max>
http_req POST "/api/v2/sync/ack" "$U1_TOKEN" "{\"pts\":${MAX_PTS}}"
assert_status 200 "8. u1 POST /api/v2/sync/ack {pts:${MAX_PTS}}"
ACK_MAX_BODY="$LAST_BODY"
ACK_MAX_VAL="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["pts"])')"
[[ "$ACK_MAX_VAL" == "$MAX_PTS" ]] || fail "8. 期望 ack 返回 pts=${MAX_PTS}，实际 ${ACK_MAX_BODY}"
pass "8. POST /api/v2/sync/ack {pts:${MAX_PTS}} -> 200, response=${ACK_MAX_BODY}"

# 9. 再 ack 一个更小的 pts -> 单调不回退
http_req POST "/api/v2/sync/ack" "$U1_TOKEN" "{\"pts\":${MIN_PTS}}"
assert_status 200 "9. u1 POST /api/v2/sync/ack 更小 pts=${MIN_PTS}"
ACK_SMALL_BODY="$LAST_BODY"
ACK_SMALL_VAL="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["pts"])')"
[[ "$ACK_SMALL_VAL" == "$MAX_PTS" ]] || fail "9. 期望游标保持 ${MAX_PTS} 不回退，实际 ${ACK_SMALL_BODY}"
pass "9. 更小 pts=${MIN_PTS} ack 不回退 -> 200, response=${ACK_SMALL_BODY}"

# 10. 不传 since 续拉：先空，再新增 1 条后仅返回新增事件
http_req GET "/api/v2/sync" "$U1_TOKEN"
assert_status 200 "10a. u1 无 since 续拉（已全部 ack）"
RESUME_EMPTY_BODY="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
max_pts = int(sys.argv[2])
assert d["events"] == [], f"expected empty events after ack, got {d}"
assert d["nextPts"] == max_pts, f"expected nextPts={max_pts}, got {d}"
assert d["hasMore"] is False, f"expected hasMore=false, got {d}"
' "$MAX_PTS"
echo "INFO: resume_empty=${RESUME_EMPTY_BODY}"

http_req PUT "/api/chats/${CHAT1_ID}/settings" "$U1_TOKEN" '{"archived":true}'
assert_status 200 "10b. 触发新增事件 chat1 archived=true"

http_req GET "/api/v2/sync" "$U1_TOKEN"
assert_status 200 "10c. u1 无 since 续拉（仅返回新增事件）"
RESUME_INC_BODY="$LAST_BODY"
NEW_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
max_pts = int(sys.argv[2])
chat1 = sys.argv[3]
events = d["events"]
assert len(events) == 1, f"expected 1 incremental event, got {d}"
assert events[0]["pts"] > max_pts, f"expected pts > {max_pts}, got {events[0]}"
assert events[0]["conversationId"] == chat1, f"unexpected conversationId: {events[0]}"
assert d["nextPts"] == events[0]["pts"], f"expected nextPts == new pts, got {d}"
print(events[0]["pts"])
' "$MAX_PTS" "$CHAT1_ID")"
echo "INFO: resume_incremental=${RESUME_INC_BODY}"
pass "10. 无 since 续拉正确：先返回 []（nextPts=${MAX_PTS}），新增事件后仅返回 1 条 (pts=${NEW_PTS} > ${MAX_PTS})"

# 11. conversationId 过滤
http_req GET "/api/v2/sync?since=0&limit=50&conversationId=${CHAT1_ID}" "$U1_TOKEN"
assert_status 200 "11. u1 按 conversationId=${CHAT1_ID} 过滤"
FILTER_BODY="$LAST_BODY"
FILTER_COUNT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1 = sys.argv[2]
events = d["events"]
assert len(events) >= 3, f"expected >=3 chat1 events (created, pinned, disappearing, archived), got {d}"
assert all(e.get("conversationId") == chat1 for e in events), f"filter leaked other conversations: {d}"
print(len(events))
' "$CHAT1_ID")"
echo "INFO: filter_chat1=${FILTER_BODY}"
pass "11. conversationId=${CHAT1_ID} 过滤 -> 200, count=${FILTER_COUNT}，全部归属 chat1"

# 12. 跨用户 & 群哨兵成员可见性隔离
http_req GET "/api/v2/sync?since=0&limit=50" "$U2_TOKEN"
assert_status 200 "12a. u2 拉取自身可见事件"
U2_BODY="$LAST_BODY"
U2_COUNT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1 = sys.argv[2]
events = d["events"]
assert len(events) >= 1, f"expected u2 to see >=1 shared chat1 event, got {d}"
assert events[0]["conversationId"] == chat1, f"unexpected u2 event: {events[0]}"
print(len(events))
' "$CHAT1_ID")"
echo "INFO: u2_sync=${U2_BODY}"

http_req GET "/api/v2/sync?since=0&limit=50&conversationId=${GRP1_ID}" "$U3_TOKEN"
assert_status 200 "12b. 非群成员 u3 按 grp1 过滤"
U3_BODY="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d["events"] == [], f"non-member u3 leaked group events: {d}"
'
echo "INFO: u3_group_filter=${U3_BODY}"
pass "12. 隔离性通过：u2 仅见 chat1 共享事件 (count=${U2_COUNT})，非群成员 u3 对 grp1 可见数为 0"

# 13. 非法参数 -> 400
http_req GET "/api/v2/sync?since=-1" "$U1_TOKEN"
assert_status 400 "13a. since=-1"
http_req GET "/api/v2/sync?since=notanumber" "$U1_TOKEN"
assert_status 400 "13b. since=notanumber"
http_req GET "/api/v2/sync?conversationId=bad/id" "$U1_TOKEN"
assert_status 400 "13c. conversationId=bad/id"
http_req POST "/api/v2/sync/ack" "$U1_TOKEN" '{"pts":-5}'
assert_status 400 "13d. ack pts=-5"
http_req POST "/api/v2/sync/ack" "$U1_TOKEN" '{}'
assert_status 400 "13e. ack {}"
pass "13. 非法参数 (since=-1 / since=notanumber / bad conversationId / pts=-5 / {}) 均返回 400"

# 14. 真实 WebSocket -> PRESENCE 事件端到端验证（含 30s 节流与跨用户隔离）
WS_URL="ws://127.0.0.1:${PORT}/ws"
WS_READY_FILE="$TMP_DIR/ws_ready"
WS_CLOSE_FILE="$TMP_DIR/ws_close"
WS_ERR_FILE="$TMP_DIR/ws_err"

# 14a. 使用 u1 token（Authorization: Bearer）连接 /ws 并确认握手成功
WS_TOKEN="$U1_TOKEN" python3 - "$WS_URL" "$WS_READY_FILE" "$WS_CLOSE_FILE" "$WS_ERR_FILE" <<'PYWS' &
import asyncio
import os
import sys
import time
from websockets.asyncio.client import connect

ws_url, ready_file, close_file, err_file = sys.argv[1:5]
token = os.environ["WS_TOKEN"]

async def main() -> None:
    try:
        async with connect(
            ws_url,
            additional_headers={"Authorization": f"Bearer {token}"},
            open_timeout=10,
            close_timeout=5,
        ) as ws:
            # 短暂停留，确保服务端鉴权/注册未立刻以 1008 VIOLATED_POLICY 关闭连接
            await asyncio.sleep(0.3)
            if ws.state.name != "OPEN":
                raise RuntimeError(
                    f"ws closed right after handshake: state={ws.state.name} "
                    f"code={ws.close_code} reason={ws.close_reason}"
                )
            with open(ready_file, "w", encoding="utf-8") as f:
                f.write(f"{ws.state.name}\n")
            deadline = time.monotonic() + 60.0
            while time.monotonic() < deadline:
                if os.path.exists(close_file):
                    break
                if ws.state.name != "OPEN":
                    raise RuntimeError(
                        f"ws disconnected unexpectedly: state={ws.state.name} "
                        f"code={ws.close_code} reason={ws.close_reason}"
                    )
                await asyncio.sleep(0.1)
    except Exception as exc:
        with open(err_file, "w", encoding="utf-8") as f:
            f.write(f"{type(exc).__name__}: {exc}\n")
        sys.exit(1)

asyncio.run(main())
PYWS
WS_PID=$!

ws_handshake_ok=0
for _ in $(seq 1 120); do
  if [[ -f "$WS_READY_FILE" ]]; then
    WS_READY_INFO="$(cat "$WS_READY_FILE")"
    ws_handshake_ok=1
    break
  fi
  if [[ -f "$WS_ERR_FILE" ]]; then
    fail "14a. WS 连接 ${WS_URL} 失败: $(cat "$WS_ERR_FILE")"
  fi
  if ! kill -0 "$WS_PID" 2>/dev/null; then
    fail "14a. WS 客户端进程提前退出（无 ready 文件，err=$(cat "$WS_ERR_FILE" 2>/dev/null || echo none)）"
  fi
  sleep 0.1
done
if [[ "$ws_handshake_ok" != "1" ]]; then
  fail "14a. WS 连接 ${WS_URL} 握手超时（12s）"
fi
pass "14a. u1 WS 连接 ${WS_URL} 握手成功（Authorization: Bearer，state=${WS_READY_INFO}）"

# 14b. 轮询 GET /api/v2/sync?since=0&limit=50，断言出现 PRESENCE 事件（总等待上限 <= 45s）
PRESENCE_MAX_WAIT_SEC=40
PRESENCE_START_TS="$(date +%s)"
PRESENCE_FOUND=0
PRESENCE_MATCH_INFO=""
while true; do
  http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
  assert_status 200 "14b. 轮询 u1 GET /api/v2/sync?since=0&limit=50"
  PRESENCE_MATCH_INFO="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
matches = [
    e for e in d.get("events", [])
    if e.get("kind") == "PRESENCE"
    and e.get("conversationId") is None
    and e.get("payloadRef") == "presence"
]
if matches:
    print(json.dumps({"count": len(matches), "pts": [m["pts"] for m in matches], "first": matches[0]}, ensure_ascii=False))
')"
  if [[ -n "$PRESENCE_MATCH_INFO" ]]; then
    PRESENCE_FOUND=1
    break
  fi
  NOW_TS="$(date +%s)"
  if (( NOW_TS - PRESENCE_START_TS >= PRESENCE_MAX_WAIT_SEC )); then
    break
  fi
  sleep 0.5
done
if [[ "$PRESENCE_FOUND" != "1" ]]; then
  fail "14b. 在 ${PRESENCE_MAX_WAIT_SEC}s 内未观察到 u1 PRESENCE 事件 (kind=PRESENCE, conversationId=null, payloadRef=presence)，last_body=${LAST_BODY}"
fi
U1_PRESENCE_BODY_14B="$LAST_BODY"
U1_PRESENCE_PTS="$(python3 -c 'import json,sys; print(json.loads(sys.argv[1])["pts"][0])' "$PRESENCE_MATCH_INFO")"
U1_PRESENCE_COUNT_14B="$(python3 -c 'import json,sys; print(json.loads(sys.argv[1])["count"])' "$PRESENCE_MATCH_INFO")"
echo "INFO: u1_presence_14b=${U1_PRESENCE_BODY_14B}"
pass "14b. u1 sync 出现 PRESENCE 事件 (count=${U1_PRESENCE_COUNT_14B}, match=${PRESENCE_MATCH_INFO})"

# 14c. 断开 WS（触发末连接断开 -> markOffline），立即再拉 sync，断言 30s 节流生效（不出现第二条 PRESENCE）
touch "$WS_CLOSE_FILE"
if ! wait "$WS_PID"; then
  WS_ERR_TEXT="$(cat "$WS_ERR_FILE" 2>/dev/null || echo unknown)"
  WS_PID=""
  fail "14c. WS 断开阶段客户端异常退出: ${WS_ERR_TEXT}"
fi
WS_PID=""
# 短暂等待服务端 finally -> PresenceService.markOffline 完成（相对 30s 节流窗仍属立即）
sleep 0.5
http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
assert_status 200 "14c. 断开 WS 后 u1 GET /api/v2/sync?since=0&limit=50"
U1_PRESENCE_BODY_14C="$LAST_BODY"
echo "INFO: u1_presence_after_close=${U1_PRESENCE_BODY_14C}"
PRESENCE_14C_CHECK="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
expected_pts = int(sys.argv[2])
presence = [e for e in d.get("events", []) if e.get("kind") == "PRESENCE"]
pts_list = [e["pts"] for e in presence]
if len(presence) != 1 or pts_list != [expected_pts]:
    print(f"MISMATCH count={len(presence)} pts={pts_list}")
else:
    print(f"OK count=1 pts={pts_list}")
' "$U1_PRESENCE_PTS")"
if [[ "$PRESENCE_14C_CHECK" != OK* ]]; then
  fail "14c. 断开 WS 后立即拉取出现非预期 PRESENCE 事件（30s 节流未生效）: ${PRESENCE_14C_CHECK}, body=${U1_PRESENCE_BODY_14C}"
fi
pass "14c. 断开 WS 后立即再拉 sync，未出现第二条 PRESENCE 事件（30s 节流生效，${PRESENCE_14C_CHECK}）"

# 14d. 断言 u1 的 PRESENCE 事件不会出现在 u2 的流里
http_req GET "/api/v2/sync?since=0&limit=50" "$U2_TOKEN"
assert_status 200 "14d. u2 GET /api/v2/sync?since=0&limit=50"
U2_PRESENCE_BODY_14D="$LAST_BODY"
echo "INFO: u2_presence_check=${U2_PRESENCE_BODY_14D}"
U2_PRESENCE_COUNT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
presence = [e for e in d.get("events", []) if e.get("kind") == "PRESENCE"]
print(len(presence))
')"
if [[ "$U2_PRESENCE_COUNT" != "0" ]]; then
  fail "14d. u2 流中意外出现 PRESENCE 事件 (count=${U2_PRESENCE_COUNT}), body=${U2_PRESENCE_BODY_14D}"
fi
pass "14d. u2 流中 PRESENCE 事件计数为 0（用户级隔离通过）"

# 15. 真实 Bot -> GROUP_MESSAGE / MESSAGE 事件端到端验证
# 15a. u1 POST /api/bots 创建机器人并获取 botId 与一次性 token（tokenOnce）
BOT_USERNAME="sync_e2e_bot_${PORT}"
http_req POST "/api/bots" "$U1_TOKEN" "{\"name\":\"Sync E2E Bot\",\"username\":\"${BOT_USERNAME}\",\"description\":\"phase4 sync e2e bot\"}"
assert_status_2xx "15a. u1 POST /api/bots 创建机器人"
BOT_CREATE_INFO="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
bot_id = d.get("id", "")
token = d.get("tokenOnce", "")
prefix = d.get("tokenPrefix", "")
username = d.get("username", "")
assert bot_id, f"missing id: {d}"
assert token, f"missing tokenOnce: {d}"
redacted = {k: (f"<redacted len={len(v)}>" if k == "tokenOnce" and isinstance(v, str) else v) for k, v in d.items()}
print(bot_id)
print(token)
print(prefix)
print(username)
print(json.dumps(redacted, ensure_ascii=False))
')"
BOT_ID="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '1p')"
BOT_TOKEN="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '2p')"
BOT_TOKEN_PREFIX="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '3p')"
BOT_ACTUAL_USERNAME="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '4p')"
BOT_CREATE_REDACTED="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '5p')"
echo "INFO: bot_created=${BOT_CREATE_REDACTED}"
pass "15a. u1 POST /api/bots -> HTTP ${LAST_STATUS}, botId=${BOT_ID}, username=${BOT_ACTUAL_USERNAME}, tokenPrefix=${BOT_TOKEN_PREFIX}, tokenOnceLen=${#BOT_TOKEN}"

# 15b. u1 POST /api/chats/${GRP1_ID}/bots 把 bot 拉进 grp1
http_req POST "/api/chats/${GRP1_ID}/bots" "$U1_TOKEN" "{\"botId\":\"${BOT_ID}\"}"
assert_status_2xx "15b. u1 POST /api/chats/${GRP1_ID}/bots 邀请机器人进群"
BOT_ADD_BODY="$LAST_BODY"
echo "INFO: bot_added_to_grp1=${BOT_ADD_BODY}"
pass "15b. u1 POST /api/chats/${GRP1_ID}/bots -> HTTP ${LAST_STATUS}, body=${BOT_ADD_BODY}"

# 记录发消息前 grp1 已有事件最大 pts（含此前 created/metadata_changed 及入群事件）
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U1_TOKEN"
assert_status 200 "15c前置. u1 读取发消息前 grp1 事件水位"
GRP1_BEFORE_BOT_BODY="$LAST_BODY"
PREV_GRP1_MAX_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
pts_list = [e["pts"] for e in d.get("events", [])]
print(max(pts_list) if pts_list else 0)
')"
echo "INFO: grp1_sync_before_bot_msg=${GRP1_BEFORE_BOT_BODY}"

# 15c. 用 bot token（Authorization: Bearer <tokenOnce>）POST /api/bot/sendMessage 向 grp1 发文本
http_req POST "/api/bot/sendMessage" "$BOT_TOKEN" "{\"chatId\":\"${GRP1_ID}\",\"text\":\"sync-e2e-group-msg-${PORT}\"}"
assert_status_2xx "15c. bot POST /api/bot/sendMessage 向 grp1 发消息"
BOT_GRP_SEND_BODY="$LAST_BODY"
GRP_MSG_ID="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
mid = d.get("messageId", "")
assert d.get("ok") is True and mid, f"unexpected sendMessage response: {d}"
print(mid)
')"
echo "INFO: bot_grp_send=${BOT_GRP_SEND_BODY}"
pass "15c. bot POST /api/bot/sendMessage (grp1) -> HTTP ${LAST_STATUS}, body=${BOT_GRP_SEND_BODY}"

# 15d. u1 GET /api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID} 断言出现 GROUP_MESSAGE 且 pts 严格单调增加
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U1_TOKEN"
assert_status 200 "15d. u1 GET /api/v2/sync (grp1)"
GRP1_AFTER_BOT_BODY="$LAST_BODY"
echo "INFO: grp1_sync_after_bot_msg=${GRP1_AFTER_BOT_BODY}"
GRP_MSG_MATCH="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, msg_id, prev_max = sys.argv[2], sys.argv[3], int(sys.argv[4])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"pts not strictly ascending: {pts_list}"
matches = [
    e for e in events
    if e.get("kind") == "GROUP_MESSAGE"
    and e.get("conversationId") == grp1
    and e.get("payloadRef") == msg_id
]
assert len(matches) == 1, f"expected 1 GROUP_MESSAGE for msg_id={msg_id}, got matches={matches}, events={events}"
m = matches[0]
m_pts = m["pts"]
assert m_pts > prev_max, f"expected GROUP_MESSAGE pts ({m_pts}) > prev_grp1_max_pts ({prev_max})"
print(m_pts)
' "$GRP1_ID" "$GRP_MSG_ID" "$PREV_GRP1_MAX_PTS")"
pass "15d. u1 sync(grp1) 出现 GROUP_MESSAGE (pts=${GRP_MSG_MATCH} > prev_max=${PREV_GRP1_MAX_PTS}, payloadRef=${GRP_MSG_ID})"

# 15e. u3（非群成员）用同一 conversationId 拉取，断言看不到该 GROUP_MESSAGE（返回空且不含该 pts）
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U3_TOKEN"
assert_status 200 "15e. u3 (非群成员) GET /api/v2/sync (grp1)"
U3_GRP1_AFTER_BOT_BODY="$LAST_BODY"
echo "INFO: u3_grp1_sync_after_bot_msg=${U3_GRP1_AFTER_BOT_BODY}"
json_py '
import json, sys
d = json.loads(sys.argv[1])
msg_id, msg_pts = sys.argv[2], int(sys.argv[3])
events = d.get("events", [])
leaked = [
    e for e in events
    if e.get("pts") == msg_pts or e.get("kind") == "GROUP_MESSAGE" or e.get("payloadRef") == msg_id
]
assert not leaked, f"non-member u3 saw GROUP_MESSAGE: leaked={leaked}, body={d}"
assert events == [], f"non-member u3 leaked grp1 events: {d}"
' "$GRP_MSG_ID" "$GRP_MSG_MATCH"
pass "15e. 非群成员 u3 sync(grp1) 返回空，未泄露 GROUP_MESSAGE (pts=${GRP_MSG_MATCH}, payloadRef=${GRP_MSG_ID})"

# 15f. 私聊路径：u1 通过 POST /api/bots/${BOT_ID}/dm 建立与 bot 的 1:1 会话，bot 发消息 -> u1 sync 出现 MESSAGE
http_req POST "/api/bots/${BOT_ID}/dm" "$U1_TOKEN"
assert_status_2xx "15f. u1 POST /api/bots/${BOT_ID}/dm 创建与 bot 的私聊"
BOT_DM_CREATE_BODY="$LAST_BODY"
BOT_DM_ID="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
cid = d.get("id", "")
assert cid, f"missing dm chat id: {d}"
print(cid)
')"
echo "INFO: bot_dm_created=${BOT_DM_CREATE_BODY}"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${BOT_DM_ID}" "$U1_TOKEN"
assert_status 200 "15f前置. u1 读取发消息前 bot DM 事件水位"
DM_BEFORE_BOT_BODY="$LAST_BODY"
PREV_DM_MAX_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
pts_list = [e["pts"] for e in d.get("events", [])]
print(max(pts_list) if pts_list else 0)
')"
echo "INFO: dm_sync_before_bot_msg=${DM_BEFORE_BOT_BODY}"

http_req POST "/api/bot/sendMessage" "$BOT_TOKEN" "{\"chatId\":\"${BOT_DM_ID}\",\"text\":\"sync-e2e-dm-msg-${PORT}\"}"
assert_status_2xx "15f. bot POST /api/bot/sendMessage 向 DM 发消息"
BOT_DM_SEND_BODY="$LAST_BODY"
DM_MSG_ID="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
mid = d.get("messageId", "")
assert d.get("ok") is True and mid, f"unexpected dm sendMessage response: {d}"
print(mid)
')"
echo "INFO: bot_dm_send=${BOT_DM_SEND_BODY}"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${BOT_DM_ID}" "$U1_TOKEN"
assert_status 200 "15f. u1 GET /api/v2/sync (bot DM)"
DM_AFTER_BOT_BODY="$LAST_BODY"
echo "INFO: dm_sync_after_bot_msg=${DM_AFTER_BOT_BODY}"
DM_MSG_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
dm_id, msg_id, prev_dm_max, grp_msg_pts = sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"pts not strictly ascending: {pts_list}"
matches = [
    e for e in events
    if e.get("kind") == "MESSAGE"
    and e.get("conversationId") == dm_id
    and e.get("payloadRef") == msg_id
]
assert len(matches) == 1, f"expected 1 MESSAGE for msg_id={msg_id}, got matches={matches}, events={events}"
m = matches[0]
m_pts = m["pts"]
assert m_pts > prev_dm_max, f"expected MESSAGE pts ({m_pts}) > prev_dm_max ({prev_dm_max})"
assert m_pts > grp_msg_pts, f"expected MESSAGE pts ({m_pts}) > grp_msg_pts ({grp_msg_pts})"
print(m_pts)
' "$BOT_DM_ID" "$DM_MSG_ID" "$PREV_DM_MAX_PTS" "$GRP_MSG_MATCH")"
pass "15f. u1 sync(bot_dm=${BOT_DM_ID}) 出现 MESSAGE (pts=${DM_MSG_PTS} > prev_dm_max=${PREV_DM_MAX_PTS} / grp_msg_pts=${GRP_MSG_MATCH}, payloadRef=${DM_MSG_ID})"

# 16. 真实 E2EE libsignal 加密 -> POST /api/v2/messages -> MESSAGE 同步事件端到端验证
# 记录发送前 u1 与 u2 在 chat1 的事件水位与 MESSAGE 计数
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${CHAT1_ID}" "$U1_TOKEN"
assert_status 200 "16前置. u1 读取发送前 chat1 事件水位"
U1_CHAT1_BEFORE_E2EE="$LAST_BODY"
read -r PREV_U1_CHAT1_MAX_PTS PREV_U1_CHAT1_MSG_COUNT <<<"$(json_py '
import json, sys
events = json.loads(sys.argv[1]).get("events", [])
max_pts = max((e["pts"] for e in events), default=0)
msg_cnt = sum(1 for e in events if e.get("kind") == "MESSAGE")
print(f"{max_pts} {msg_cnt}")
')"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${CHAT1_ID}" "$U2_TOKEN"
assert_status 200 "16前置. u2 读取发送前 chat1 事件水位"
U2_CHAT1_BEFORE_E2EE="$LAST_BODY"
read -r PREV_U2_CHAT1_MAX_PTS PREV_U2_CHAT1_MSG_COUNT <<<"$(json_py '
import json, sys
events = json.loads(sys.argv[1]).get("events", [])
max_pts = max((e["pts"] for e in events), default=0)
msg_cnt = sum(1 for e in events if e.get("kind") == "MESSAGE")
print(f"{max_pts} {msg_cnt}")
')"
echo "INFO: e2ee_before u1_max_pts=${PREV_U1_CHAT1_MAX_PTS} u1_msg_cnt=${PREV_U1_CHAT1_MSG_COUNT} u2_max_pts=${PREV_U2_CHAT1_MAX_PTS} u2_msg_cnt=${PREV_U2_CHAT1_MSG_COUNT}"

# 16a. u1 拉取 u2 prekey-bundle 并用 libsignal 建立会话加密文本
http_req GET "/api/keys/u2/prekey-bundle" "$U1_TOKEN"
assert_status 200 "16a. u1 GET /api/keys/u2/prekey-bundle"
U2_BUNDLE_BODY="$LAST_BODY"
BUNDLE_FIELDS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
for k in ("registrationId", "deviceId", "identityKey", "signedPreKeyId", "signedPreKey", "signedPreKeySignature"):
    assert d.get(k) not in (None, ""), f"missing bundle field {k}: {d}"
print(d["registrationId"])
print(d["deviceId"])
print(d["identityKey"])
print(d["signedPreKeyId"])
print(d["signedPreKey"])
print(d["signedPreKeySignature"])
print("" if d.get("preKeyId") is None else d["preKeyId"])
print("" if d.get("preKey") is None else d["preKey"])
')"
U2_REG_ID="$(printf '%s\n' "$BUNDLE_FIELDS" | sed -n '1p')"
U2_DEV_ID="$(printf '%s\n' "$BUNDLE_FIELDS" | sed -n '2p')"
U2_IK="$(printf '%s\n' "$BUNDLE_FIELDS" | sed -n '3p')"
U2_SPK_ID="$(printf '%s\n' "$BUNDLE_FIELDS" | sed -n '4p')"
U2_SPK="$(printf '%s\n' "$BUNDLE_FIELDS" | sed -n '5p')"
U2_SPK_SIG="$(printf '%s\n' "$BUNDLE_FIELDS" | sed -n '6p')"
U2_PREKEY_ID="$(printf '%s\n' "$BUNDLE_FIELDS" | sed -n '7p')"
U2_PREKEY="$(printf '%s\n' "$BUNDLE_FIELDS" | sed -n '8p')"
echo "INFO: u2_prekey_bundle=${U2_BUNDLE_BODY}"

write_encrypt_java
E2EE_PLAINTEXT="sync-e2e-e2ee-msg-${PORT}"
E2EE_CT_JSON="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/EncryptMsg.java" \
  "$TMP_DIR/u1_identity.txt" "u2" \
  "$U2_REG_ID" "$U2_DEV_ID" "$U2_IK" \
  "$U2_SPK_ID" "$U2_SPK" "$U2_SPK_SIG" \
  "$U2_PREKEY_ID" "$U2_PREKEY" \
  "$E2EE_PLAINTEXT")"
E2EE_CT_PARSED="$(python3 -c '
import base64, json, sys
d = json.loads(sys.argv[1])
ct_type = d["ciphertextType"]
raw_type = d["rawType"]
ct_bytes = d["ciphertextBytes"]
ct_b64 = d["ciphertext"]
assert ct_type in ("PREKEY", "SIGNAL"), f"unexpected ciphertextType: {d}"
raw = base64.b64decode(ct_b64, validate=True)
assert len(raw) == ct_bytes and len(raw) > 0, f"invalid ciphertext bytes: {d}"
print(f"{ct_type} {raw_type} {ct_bytes} {ct_b64}")
' "$E2EE_CT_JSON")"
read -r E2EE_CT_TYPE E2EE_RAW_TYPE E2EE_CT_BYTES E2EE_CT_B64 <<<"$E2EE_CT_PARSED"
echo "INFO: libsignal_encrypted={\"ciphertextType\":\"${E2EE_CT_TYPE}\",\"rawType\":${E2EE_RAW_TYPE},\"ciphertextBytes\":${E2EE_CT_BYTES},\"b64Len\":${#E2EE_CT_B64}}"
pass "16a. u1 拉取 u2 prekey-bundle 并用 libsignal 加密成功 (deviceId=${U2_DEV_ID}, preKeyId=${U2_PREKEY_ID:-none}, ciphertextType=${E2EE_CT_TYPE}, rawType=${E2EE_RAW_TYPE}, ciphertextBytes=${E2EE_CT_BYTES})"

# 16b. u1 POST /api/v2/messages 发送该密文信封（kind=DATA）
E2EE_MSG_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
E2EE_CLIENT_TS="$(python3 -c 'import time; print(int(time.time() * 1000))')"
E2EE_SEND_REQ="$(python3 -c '
import json, sys
mid, cid, ts, dev_id, ct_type, ct_b64 = sys.argv[1:7]
print(json.dumps({
    "id": mid,
    "conversationId": cid,
    "kind": "DATA",
    "clientTimestamp": int(ts),
    "attachmentIds": [],
    "envelopes": [{
        "recipientUserId": "u2",
        "recipientDeviceId": int(dev_id),
        "ciphertextType": ct_type,
        "ciphertext": ct_b64,
    }],
}))
' "$E2EE_MSG_ID" "$CHAT1_ID" "$E2EE_CLIENT_TS" "$U2_DEV_ID" "$E2EE_CT_TYPE" "$E2EE_CT_B64")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$E2EE_SEND_REQ"
assert_status_2xx "16b. u1 POST /api/v2/messages 发送 E2EE 信封"
E2EE_SEND_RESP="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
expected_id = sys.argv[2]
assert d.get("messageId") == expected_id, f"messageId mismatch: expected={expected_id}, got={d}"
assert d.get("envelopeCount") == 1, f"expected envelopeCount=1, got={d}"
assert d.get("idempotentReplay") is False, f"expected idempotentReplay=false, got={d}"
' "$E2EE_MSG_ID"
echo "INFO: e2ee_send_resp=${E2EE_SEND_RESP}"
pass "16b. u1 POST /api/v2/messages (kind=DATA, id=${E2EE_MSG_ID}) -> HTTP ${LAST_STATUS}, body=${E2EE_SEND_RESP}"

# 16c. u1 与 u2 各自 GET /api/v2/sync?since=0&limit=100&conversationId=${CHAT1_ID}
#      断言双方均出现 kind=MESSAGE 且 payloadRef==messageId 的唯一事件
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${CHAT1_ID}" "$U1_TOKEN"
assert_status 200 "16c. u1 GET /api/v2/sync (chat1)"
U1_CHAT1_AFTER_E2EE="$LAST_BODY"
echo "INFO: u1_chat1_sync_after_e2ee=${U1_CHAT1_AFTER_E2EE}"
U1_E2EE_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1, msg_id, prev_max = sys.argv[2], sys.argv[3], int(sys.argv[4])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u1 pts not strictly ascending: {pts_list}"
matches = [e for e in events if e.get("kind") == "MESSAGE" and e.get("conversationId") == chat1 and e.get("payloadRef") == msg_id]
assert len(matches) == 1, f"u1 expected 1 MESSAGE for {msg_id}, got matches={matches}, events={events}"
m_pts = matches[0]["pts"]
assert m_pts > prev_max, f"u1 MESSAGE pts ({m_pts}) <= prev_max ({prev_max})"
print(m_pts)
' "$CHAT1_ID" "$E2EE_MSG_ID" "$PREV_U1_CHAT1_MAX_PTS")"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${CHAT1_ID}" "$U2_TOKEN"
assert_status 200 "16c. u2 GET /api/v2/sync (chat1)"
U2_CHAT1_AFTER_E2EE="$LAST_BODY"
echo "INFO: u2_chat1_sync_after_e2ee=${U2_CHAT1_AFTER_E2EE}"
U2_E2EE_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1, msg_id, prev_max = sys.argv[2], sys.argv[3], int(sys.argv[4])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u2 pts not strictly ascending: {pts_list}"
matches = [e for e in events if e.get("kind") == "MESSAGE" and e.get("conversationId") == chat1 and e.get("payloadRef") == msg_id]
assert len(matches) == 1, f"u2 expected 1 MESSAGE for {msg_id}, got matches={matches}, events={events}"
m_pts = matches[0]["pts"]
assert m_pts > prev_max, f"u2 MESSAGE pts ({m_pts}) <= prev_max ({prev_max})"
print(m_pts)
' "$CHAT1_ID" "$E2EE_MSG_ID" "$PREV_U2_CHAT1_MAX_PTS")"
pass "16c. u1/u2 sync(chat1) 双方均出现唯一 MESSAGE (payloadRef=${E2EE_MSG_ID}, u1_pts=${U1_E2EE_PTS} > ${PREV_U1_CHAT1_MAX_PTS}, u2_pts=${U2_E2EE_PTS} > ${PREV_U2_CHAT1_MAX_PTS})"

# 16d. u3（非成员）同 conversationId 拉取 -> 不得看到该事件
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${CHAT1_ID}" "$U3_TOKEN"
assert_status 200 "16d. u3 (非成员) GET /api/v2/sync (chat1)"
U3_CHAT1_AFTER_E2EE="$LAST_BODY"
echo "INFO: u3_chat1_sync_after_e2ee=${U3_CHAT1_AFTER_E2EE}"
json_py '
import json, sys
d = json.loads(sys.argv[1])
msg_id, u1_pts, u2_pts = sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
events = d.get("events", [])
leaked = [e for e in events if e.get("pts") in (u1_pts, u2_pts) or e.get("kind") == "MESSAGE" or e.get("payloadRef") == msg_id]
assert not leaked, f"non-member u3 saw chat1 MESSAGE: leaked={leaked}, body={d}"
assert events == [], f"non-member u3 leaked chat1 events: {d}"
' "$E2EE_MSG_ID" "$U1_E2EE_PTS" "$U2_E2EE_PTS"
pass "16d. 非成员 u3 sync(chat1) 返回空，未泄露 MESSAGE (u1_pts=${U1_E2EE_PTS}, u2_pts=${U2_E2EE_PTS}, payloadRef=${E2EE_MSG_ID})"

# 16e. 负向验证：缺 envelopes（空数组 / 缺字段）与收件人非会话成员 -> 4xx，且不新增 MESSAGE 事件
NEG_EMPTY_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
NEG_EMPTY_REQ="$(python3 -c '
import json, sys
mid, cid, ts = sys.argv[1:4]
print(json.dumps({"id": mid, "conversationId": cid, "kind": "DATA", "clientTimestamp": int(ts), "attachmentIds": [], "envelopes": []}))
' "$NEG_EMPTY_ID" "$CHAT1_ID" "$((E2EE_CLIENT_TS + 1))")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$NEG_EMPTY_REQ"
assert_status_4xx "16e-1. 空 envelopes=[] 应被拒绝"
NEG_EMPTY_STATUS="$LAST_STATUS"
NEG_EMPTY_BODY="$LAST_BODY"
echo "INFO: neg_empty_envelopes status=${NEG_EMPTY_STATUS} body=${NEG_EMPTY_BODY}"

NEG_OMIT_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
NEG_OMIT_REQ="$(python3 -c '
import json, sys
mid, cid, ts = sys.argv[1:4]
print(json.dumps({"id": mid, "conversationId": cid, "kind": "DATA", "clientTimestamp": int(ts), "attachmentIds": []}))
' "$NEG_OMIT_ID" "$CHAT1_ID" "$((E2EE_CLIENT_TS + 2))")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$NEG_OMIT_REQ"
assert_status_4xx "16e-2. 缺 envelopes 字段应被拒绝"
NEG_OMIT_STATUS="$LAST_STATUS"
NEG_OMIT_BODY="$LAST_BODY"
echo "INFO: neg_omit_envelopes status=${NEG_OMIT_STATUS} body=${NEG_OMIT_BODY}"

NEG_NONMEM_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
NEG_NONMEM_REQ="$(python3 -c '
import json, sys
mid, cid, ts, ct_type, ct_b64 = sys.argv[1:6]
print(json.dumps({
    "id": mid,
    "conversationId": cid,
    "kind": "DATA",
    "clientTimestamp": int(ts),
    "attachmentIds": [],
    "envelopes": [{"recipientUserId": "u3", "recipientDeviceId": 1, "ciphertextType": ct_type, "ciphertext": ct_b64}],
}))
' "$NEG_NONMEM_ID" "$CHAT1_ID" "$((E2EE_CLIENT_TS + 3))" "$E2EE_CT_TYPE" "$E2EE_CT_B64")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$NEG_NONMEM_REQ"
assert_status_4xx "16e-3. 信封收件人 u3 非 chat1 成员应被拒绝"
NEG_NONMEM_STATUS="$LAST_STATUS"
NEG_NONMEM_BODY="$LAST_BODY"
echo "INFO: neg_non_member_envelope status=${NEG_NONMEM_STATUS} body=${NEG_NONMEM_BODY}"

# 确认负向请求后 u1 与 u2 的 MESSAGE 事件计数未增加，且不含被拒绝的 messageId
check_no_extra_msg() {
  local label="$1"
  local token="$2"
  local expected_count="$3"
  local expected_pts="$4"
  http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${CHAT1_ID}" "$token"
  assert_status 200 "16e. ${label} 复查 sync(chat1)"
  json_py '
import json, sys
d = json.loads(sys.argv[1])
expected_cnt, expected_pts = int(sys.argv[2]), int(sys.argv[3])
bad_ids = set(sys.argv[4:])
events = d.get("events", [])
msgs = [e for e in events if e.get("kind") == "MESSAGE"]
assert len(msgs) == expected_cnt, f"MESSAGE count changed: expected={expected_cnt}, got={len(msgs)}, events={events}"
assert msgs[-1]["pts"] == expected_pts, f"last MESSAGE pts changed: expected={expected_pts}, got={msgs[-1]}"
assert not any(e.get("payloadRef") in bad_ids for e in events), f"rejected messageId leaked into sync: {events}"
' "$expected_count" "$expected_pts" "$NEG_EMPTY_ID" "$NEG_OMIT_ID" "$NEG_NONMEM_ID"
}
check_no_extra_msg "u1" "$U1_TOKEN" "$((PREV_U1_CHAT1_MSG_COUNT + 1))" "$U1_E2EE_PTS"
check_no_extra_msg "u2" "$U2_TOKEN" "$((PREV_U2_CHAT1_MSG_COUNT + 1))" "$U2_E2EE_PTS"
pass "16e. 负向发送均被 4xx 拒绝且未新增 MESSAGE (empty=${NEG_EMPTY_STATUS}, omit=${NEG_OMIT_STATUS}, non_member=${NEG_NONMEM_STATUS}; u1/u2 MESSAGE 计数均保持 $((PREV_U1_CHAT1_MSG_COUNT + 1)))"

# 17. 接收侧解密回环（1:1）：u2 GET /api/v2/inbox -> libsignal 解密 -> POST /api/v2/inbox/ack
# 17a. u2 拉取收件箱，断言能拿到步骤 16b 发出的 messageId 对应 envelope
http_req GET "/api/v2/inbox?limit=100" "$U2_TOKEN"
assert_status 200 "17a. u2 GET /api/v2/inbox"
U2_INBOX_BODY="$LAST_BODY"
ENV_FIELDS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
target_mid, target_cid = sys.argv[2], sys.argv[3]
envs = d.get("envelopes", [])
matches = [e for e in envs if e.get("messageId") == target_mid and e.get("conversationId") == target_cid]
assert len(matches) == 1, f"expected 1 envelope for messageId={target_mid}, got matches={len(matches)}, envelopes={envs}"
e = matches[0]
assert e.get("senderUserId") == "u1" and e.get("senderDeviceId") == 1, f"unexpected sender: {e}"
assert e.get("kind") == "DATA", f"unexpected kind: {e}"
assert e.get("ciphertextType") in ("PREKEY", "SIGNAL"), f"unexpected ciphertextType: {e}"
assert e.get("ciphertext"), f"empty ciphertext: {e}"
print(e["envelopeId"])
print(e["sequence"])
print(e["ciphertextType"])
print(e["ciphertext"])
print(e["senderUserId"])
print(e["senderDeviceId"])
' "$E2EE_MSG_ID" "$CHAT1_ID")"
U2_ENV_ID="$(printf '%s\n' "$ENV_FIELDS" | sed -n '1p')"
U2_ENV_SEQ="$(printf '%s\n' "$ENV_FIELDS" | sed -n '2p')"
U2_ENV_CT_TYPE="$(printf '%s\n' "$ENV_FIELDS" | sed -n '3p')"
U2_ENV_CT_B64="$(printf '%s\n' "$ENV_FIELDS" | sed -n '4p')"
U2_ENV_SENDER="$(printf '%s\n' "$ENV_FIELDS" | sed -n '5p')"
U2_ENV_SENDER_DEV="$(printf '%s\n' "$ENV_FIELDS" | sed -n '6p')"
echo "INFO: u2_inbox_envelope={\"envelopeId\":\"${U2_ENV_ID}\",\"sequence\":${U2_ENV_SEQ},\"messageId\":\"${E2EE_MSG_ID}\",\"ciphertextType\":\"${U2_ENV_CT_TYPE}\",\"senderUserId\":\"${U2_ENV_SENDER}\",\"senderDeviceId\":${U2_ENV_SENDER_DEV},\"ctB64Len\":${#U2_ENV_CT_B64}}"
pass "17a. u2 GET /api/v2/inbox -> 200，拿到 envelope (envelopeId=${U2_ENV_ID}, messageId=${E2EE_MSG_ID}, ciphertextType=${U2_ENV_CT_TYPE}, sequence=${U2_ENV_SEQ})"

# 17b. u2 用 libsignal（自身身份密钥 + signedPreKey + preKeys）解密 envelope，断言还原明文与 16a 原文完全一致
write_decrypt_java
U2_DEC_JSON="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/DecryptMsg.java" \
  "$TMP_DIR/u2_identity.txt" "$U2_ENV_SENDER" "$U2_ENV_SENDER_DEV" "$U2_ENV_CT_TYPE" "$U2_ENV_CT_B64")"
echo "INFO: u2_decrypted=${U2_DEC_JSON}"
U2_DEC_PLAINTEXT="$(python3 -c '
import json, sys
d = json.loads(sys.argv[1])
expected = sys.argv[2]
actual = d.get("plaintext", "")
assert actual == expected, f"plaintext mismatch: expected={expected!r}, actual={actual!r}"
print(actual)
' "$U2_DEC_JSON" "$E2EE_PLAINTEXT")"
pass "17b. u2 libsignal 解密成功，明文与 16a 原文一致 (plaintext=\"${U2_DEC_PLAINTEXT}\", bytes=${#U2_DEC_PLAINTEXT})"

# 17c. u2 POST /api/v2/inbox/ack 确认消费，再次 GET /api/v2/inbox 断言该 envelope 不再返回
http_req POST "/api/v2/inbox/ack" "$U2_TOKEN" "{\"envelopeIds\":[\"${U2_ENV_ID}\"]}"
assert_status 200 "17c. u2 POST /api/v2/inbox/ack"
U2_ACK_BODY="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d.get("acknowledged") == 1, f"expected acknowledged=1, got {d}"
'
echo "INFO: u2_inbox_ack=${U2_ACK_BODY}"

http_req GET "/api/v2/inbox?limit=100" "$U2_TOKEN"
assert_status 200 "17c. ack 后 u2 复查 GET /api/v2/inbox"
U2_INBOX_AFTER_ACK="$LAST_BODY"
echo "INFO: u2_inbox_after_ack=${U2_INBOX_AFTER_ACK}"
json_py '
import json, sys
d = json.loads(sys.argv[1])
eid, mid = sys.argv[2], sys.argv[3]
envs = d.get("envelopes", [])
left = [e for e in envs if e.get("envelopeId") == eid or e.get("messageId") == mid]
assert not left, f"envelope still returned after ack: {left}"
' "$U2_ENV_ID" "$E2EE_MSG_ID"
pass "17c. u2 POST /api/v2/inbox/ack -> 200 (${U2_ACK_BODY})，复查 inbox 不再返回 envelopeId=${U2_ENV_ID}"

# 18. 群聊哨兵（GROUP_MESSAGE）：u2 入群 grp1 -> SENDER_KEY 控制消息 + 群 DATA 消息 -> 成员可见 / 非成员不可见 / 错误 groupRevision 拒绝
# 18a前置. 查看 grp1 当前快照，邀请 u2 并由 u2 接受邀请入群
http_req GET "/api/v2/conversations/${GRP1_ID}/snapshot" "$U1_TOKEN"
assert_status 200 "18a前置. u1 读取 grp1 初始快照"
GRP1_SNAP_BEFORE="$LAST_BODY"
echo "INFO: grp1_snapshot_before_u2=${GRP1_SNAP_BEFORE}"

http_req POST "/api/chats/${GRP1_ID}/members" "$U1_TOKEN" '{"participantIds":["u2"]}'
assert_status_2xx "18a前置. u1 邀请 u2 加入 grp1"
echo "INFO: grp1_invite_u2=${LAST_BODY}"

http_req GET "/api/group-invitations" "$U2_TOKEN"
assert_status 200 "18a前置. u2 获取群邀请列表"
U2_INVITES_BODY="$LAST_BODY"
GRP1_INVITE_ID="$(json_py '
import json, sys
items = json.loads(sys.argv[1])
grp1 = sys.argv[2]
matches = [x for x in items if x.get("chatId") == grp1 and x.get("status", "PENDING") == "PENDING"]
assert len(matches) == 1, f"expected 1 pending invite for grp1={grp1}, got {items}"
print(matches[0]["id"])
' "$GRP1_ID")"

http_req POST "/api/group-invitations/${GRP1_INVITE_ID}/accept" "$U2_TOKEN"
assert_status 200 "18a前置. u2 接受 grp1 群邀请"
echo "INFO: grp1_u2_accept=${LAST_BODY}"

http_req GET "/api/v2/conversations/${GRP1_ID}/snapshot" "$U1_TOKEN"
assert_status 200 "18a前置. u1 读取 u2 入群后 grp1 快照"
GRP1_SNAP_AFTER="$LAST_BODY"
echo "INFO: grp1_snapshot_after_u2=${GRP1_SNAP_AFTER}"
GRP1_SNAP_PARSED="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d.get("isGroup") is True, f"expected isGroup=true: {d}"
rev = d.get("memberRevision")
assert isinstance(rev, int) and rev >= 1, f"invalid memberRevision: {d}"
pids = d.get("participantUserIds", [])
assert "u1" in pids and "u2" in pids, f"expected u1 and u2 in grp1: {pids}"
targets = d.get("targets", [])
assert any(t["userId"] == "u2" and t["deviceId"] == 1 for t in targets), f"expected u2:1 in targets: {targets}"
print(rev)
print(",".join(str(t["userId"]) + ":" + str(t["deviceId"]) for t in targets))
')"
GRP1_REV="$(printf '%s\n' "$GRP1_SNAP_PARSED" | sed -n '1p')"
GRP1_TARGETS_STR="$(printf '%s\n' "$GRP1_SNAP_PARSED" | sed -n '2p')"

# 记录发送前 u1 与 u2 在 grp1 的水位与 GROUP_MESSAGE 计数
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U1_TOKEN"
assert_status 200 "18a前置. u1 读取发送前 grp1 事件水位"
read -r PREV_U1_GRP1_MAX_PTS PREV_U1_GRP1_GM_COUNT <<<"$(json_py '
import json, sys
events = json.loads(sys.argv[1]).get("events", [])
mx = max((e["pts"] for e in events), default=0)
cnt = sum(1 for e in events if e.get("kind") == "GROUP_MESSAGE")
print(mx, cnt)
')"
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U2_TOKEN"
assert_status 200 "18a前置. u2 读取发送前 grp1 事件水位"
read -r PREV_U2_GRP1_MAX_PTS PREV_U2_GRP1_GM_COUNT <<<"$(json_py '
import json, sys
events = json.loads(sys.argv[1]).get("events", [])
mx = max((e["pts"] for e in events), default=0)
cnt = sum(1 for e in events if e.get("kind") == "GROUP_MESSAGE")
print(mx, cnt)
')"

# 18a. u1 生成真实 libsignal SenderKeyDistributionMessage + GroupCipher 密文，先发 kind=SENDER_KEY，再发 kind=DATA
http_req GET "/api/keys/u2/prekey-bundle" "$U1_TOKEN"
assert_status 200 "18a. u1 GET /api/keys/u2/prekey-bundle (SenderKey 分发)"
U2_BUNDLE2_FIELDS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
for k in ("registrationId", "deviceId", "identityKey", "signedPreKeyId", "signedPreKey", "signedPreKeySignature"):
    assert d.get(k) not in (None, ""), f"missing bundle field {k}: {d}"
print(d["registrationId"])
print(d["deviceId"])
print(d["identityKey"])
print(d["signedPreKeyId"])
print(d["signedPreKey"])
print(d["signedPreKeySignature"])
print("" if d.get("preKeyId") is None else d["preKeyId"])
print("" if d.get("preKey") is None else d["preKey"])
')"
G_U2_REG_ID="$(printf '%s\n' "$U2_BUNDLE2_FIELDS" | sed -n '1p')"
G_U2_DEV_ID="$(printf '%s\n' "$U2_BUNDLE2_FIELDS" | sed -n '2p')"
G_U2_IK="$(printf '%s\n' "$U2_BUNDLE2_FIELDS" | sed -n '3p')"
G_U2_SPK_ID="$(printf '%s\n' "$U2_BUNDLE2_FIELDS" | sed -n '4p')"
G_U2_SPK="$(printf '%s\n' "$U2_BUNDLE2_FIELDS" | sed -n '5p')"
G_U2_SPK_SIG="$(printf '%s\n' "$U2_BUNDLE2_FIELDS" | sed -n '6p')"
G_U2_PREKEY_ID="$(printf '%s\n' "$U2_BUNDLE2_FIELDS" | sed -n '7p')"
G_U2_PREKEY="$(printf '%s\n' "$U2_BUNDLE2_FIELDS" | sed -n '8p')"

write_group_encrypt_java
GRP_E2EE_PLAINTEXT="sync-e2e-group-e2ee-msg-${PORT}"
GRP_ENC_JSON="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/GroupEncrypt.java" \
  "$TMP_DIR/u1_identity.txt" "u1" 1 \
  "u2" "$G_U2_REG_ID" "$G_U2_DEV_ID" "$G_U2_IK" \
  "$G_U2_SPK_ID" "$G_U2_SPK" "$G_U2_SPK_SIG" \
  "$G_U2_PREKEY_ID" "$G_U2_PREKEY" \
  "$GRP_E2EE_PLAINTEXT")"
GRP_ENC_FIELDS="$(python3 -c '
import json, sys
d = json.loads(sys.argv[1])
print(d["distributionId"])
print(d["skdmRawBytes"])
print(d["skdmCiphertextType"])
print(d["skdmCiphertextBytes"])
print(d["skdmCiphertext"])
print(d["groupCiphertextType"])
print(d["groupRawType"])
print(d["groupCiphertextBytes"])
print(d["groupCiphertext"])
' "$GRP_ENC_JSON")"
GRP_DIST_ID="$(printf '%s\n' "$GRP_ENC_FIELDS" | sed -n '1p')"
GRP_SKDM_RAW_BYTES="$(printf '%s\n' "$GRP_ENC_FIELDS" | sed -n '2p')"
GRP_SKDM_CT_TYPE="$(printf '%s\n' "$GRP_ENC_FIELDS" | sed -n '3p')"
GRP_SKDM_CT_BYTES="$(printf '%s\n' "$GRP_ENC_FIELDS" | sed -n '4p')"
GRP_SKDM_CT_B64="$(printf '%s\n' "$GRP_ENC_FIELDS" | sed -n '5p')"
GRP_DATA_CT_TYPE="$(printf '%s\n' "$GRP_ENC_FIELDS" | sed -n '6p')"
GRP_DATA_RAW_TYPE="$(printf '%s\n' "$GRP_ENC_FIELDS" | sed -n '7p')"
GRP_DATA_CT_BYTES="$(printf '%s\n' "$GRP_ENC_FIELDS" | sed -n '8p')"
GRP_DATA_CT_B64="$(printf '%s\n' "$GRP_ENC_FIELDS" | sed -n '9p')"

GRP_SK_MSG_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
GRP_SK_TS="$(python3 -c 'import time; print(int(time.time() * 1000))')"
GRP_SK_REQ="$(python3 -c '
import json, sys
mid, cid, ts, rev, dev_id, ct_type, ct_b64 = sys.argv[1:8]
print(json.dumps({
    "id": mid,
    "conversationId": cid,
    "kind": "SENDER_KEY",
    "clientTimestamp": int(ts),
    "groupRevision": int(rev),
    "attachmentIds": [],
    "envelopes": [{"recipientUserId": "u2", "recipientDeviceId": int(dev_id), "ciphertextType": ct_type, "ciphertext": ct_b64}],
}))
' "$GRP_SK_MSG_ID" "$GRP1_ID" "$GRP_SK_TS" "$GRP1_REV" "$G_U2_DEV_ID" "$GRP_SKDM_CT_TYPE" "$GRP_SKDM_CT_B64")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$GRP_SK_REQ"
assert_status_2xx "18a. u1 POST /api/v2/messages (kind=SENDER_KEY)"
GRP_SK_STATUS="$LAST_STATUS"
GRP_SK_RESP="$LAST_BODY"
echo "INFO: grp1_sender_key_send status=${GRP_SK_STATUS} body=${GRP_SK_RESP} distId=${GRP_DIST_ID} skdmRawBytes=${GRP_SKDM_RAW_BYTES} skdmCtType=${GRP_SKDM_CT_TYPE} skdmCtBytes=${GRP_SKDM_CT_BYTES}"

GRP_DATA_MSG_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
GRP_DATA_TS="$((GRP_SK_TS + 1))"
GRP_DATA_REQ="$(python3 -c '
import json, sys
mid, cid, ts, rev, dev_id, ct_type, ct_b64 = sys.argv[1:8]
print(json.dumps({
    "id": mid,
    "conversationId": cid,
    "kind": "DATA",
    "clientTimestamp": int(ts),
    "groupRevision": int(rev),
    "attachmentIds": [],
    "envelopes": [{"recipientUserId": "u2", "recipientDeviceId": int(dev_id), "ciphertextType": ct_type, "ciphertext": ct_b64}],
}))
' "$GRP_DATA_MSG_ID" "$GRP1_ID" "$GRP_DATA_TS" "$GRP1_REV" "$G_U2_DEV_ID" "$GRP_DATA_CT_TYPE" "$GRP_DATA_CT_B64")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$GRP_DATA_REQ"
assert_status_2xx "18a. u1 POST /api/v2/messages (kind=DATA, grp1)"
GRP_DATA_STATUS="$LAST_STATUS"
GRP_DATA_RESP="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d.get("messageId") == sys.argv[2], f"messageId mismatch: {d}"
assert d.get("envelopeCount") == 1, f"expected envelopeCount=1: {d}"
' "$GRP_DATA_MSG_ID"
echo "INFO: grp1_data_send status=${GRP_DATA_STATUS} body=${GRP_DATA_RESP} ctType=${GRP_DATA_CT_TYPE} rawType=${GRP_DATA_RAW_TYPE} ctBytes=${GRP_DATA_CT_BYTES}"
pass "18a. u1 在 grp1 (memberRevision=${GRP1_REV}, targets=${GRP1_TARGETS_STR}) 先发 SENDER_KEY (${GRP_SK_STATUS}, id=${GRP_SK_MSG_ID}) 再发 DATA (${GRP_DATA_STATUS}, id=${GRP_DATA_MSG_ID}, ctType=${GRP_DATA_CT_TYPE}, ${GRP_DATA_CT_BYTES}B)"

# 18b. 断言成员 u1 与成员 u2 各自 GET /api/v2/sync?conversationId=grp1 都出现同一条 GROUP_MESSAGE 哨兵（同一 pts、payloadRef=messageId）
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U1_TOKEN"
assert_status 200 "18b. u1 GET /api/v2/sync (grp1)"
U1_GRP1_AFTER="$LAST_BODY"
echo "INFO: u1_grp1_sync_after_e2ee=${U1_GRP1_AFTER}"
U1_GRP1_SENTINEL_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, sk_id, data_id, prev_max = sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u1 grp1 pts not strictly ascending: {pts_list}"
assert not any(e.get("payloadRef") == sk_id for e in events), f"SENDER_KEY control message should not emit sync event: {events}"
matches = [e for e in events if e.get("kind") == "GROUP_MESSAGE" and e.get("conversationId") == grp1 and e.get("payloadRef") == data_id]
assert len(matches) == 1, f"u1 expected 1 GROUP_MESSAGE for {data_id}, got matches={matches}, events={events}"
pts = matches[0]["pts"]
assert pts > prev_max, f"u1 GROUP_MESSAGE pts ({pts}) <= prev_max ({prev_max})"
print(pts)
' "$GRP1_ID" "$GRP_SK_MSG_ID" "$GRP_DATA_MSG_ID" "$PREV_U1_GRP1_MAX_PTS")"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U2_TOKEN"
assert_status 200 "18b. u2 GET /api/v2/sync (grp1)"
U2_GRP1_AFTER="$LAST_BODY"
echo "INFO: u2_grp1_sync_after_e2ee=${U2_GRP1_AFTER}"
U2_GRP1_SENTINEL_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, sk_id, data_id, u1_pts = sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u2 grp1 pts not strictly ascending: {pts_list}"
assert not any(e.get("payloadRef") == sk_id for e in events), f"SENDER_KEY control message leaked into u2 sync: {events}"
matches = [e for e in events if e.get("kind") == "GROUP_MESSAGE" and e.get("conversationId") == grp1 and e.get("payloadRef") == data_id]
assert len(matches) == 1, f"u2 expected 1 GROUP_MESSAGE for {data_id}, got matches={matches}, events={events}"
pts = matches[0]["pts"]
assert pts == u1_pts, f"expected shared sentinel pts=={u1_pts}, got {pts}"
print(pts)
' "$GRP1_ID" "$GRP_SK_MSG_ID" "$GRP_DATA_MSG_ID" "$U1_GRP1_SENTINEL_PTS")"
pass "18b. 成员 u1 与 u2 在 sync(grp1) 看到同一条 GROUP_MESSAGE 哨兵 (pts=${U1_GRP1_SENTINEL_PTS}, payloadRef=${GRP_DATA_MSG_ID}，SENDER_KEY 未产生同步事件)"

# 18c. 非成员 u3 同 conversationId -> 不得看到该事件
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U3_TOKEN"
assert_status 200 "18c. u3 (非群成员) GET /api/v2/sync (grp1)"
U3_GRP1_AFTER_E2EE="$LAST_BODY"
echo "INFO: u3_grp1_sync_after_e2ee=${U3_GRP1_AFTER_E2EE}"
json_py '
import json, sys
d = json.loads(sys.argv[1])
data_id, s_pts = sys.argv[2], int(sys.argv[3])
events = d.get("events", [])
assert not any(e.get("pts") == s_pts or e.get("payloadRef") == data_id or e.get("kind") == "GROUP_MESSAGE" for e in events), f"u3 leaked GROUP_MESSAGE: {events}"
assert events == [], f"non-member u3 leaked grp1 events: {d}"
' "$GRP_DATA_MSG_ID" "$U1_GRP1_SENTINEL_PTS"
pass "18c. 非成员 u3 sync(grp1) 返回空，未泄露 GROUP_MESSAGE 哨兵 (pts=${U1_GRP1_SENTINEL_PTS}, payloadRef=${GRP_DATA_MSG_ID})"

# 18d. 反例：groupRevision 用错值发送 -> 断言服务端拒绝且不产生新事件
NEG_REV_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
WRONG_REV="$((GRP1_REV + 999))"
NEG_REV_REQ="$(python3 -c '
import json, sys
mid, cid, ts, rev, dev_id, ct_type, ct_b64 = sys.argv[1:8]
print(json.dumps({
    "id": mid,
    "conversationId": cid,
    "kind": "DATA",
    "clientTimestamp": int(ts),
    "groupRevision": int(rev),
    "attachmentIds": [],
    "envelopes": [{"recipientUserId": "u2", "recipientDeviceId": int(dev_id), "ciphertextType": ct_type, "ciphertext": ct_b64}],
}))
' "$NEG_REV_ID" "$GRP1_ID" "$((GRP_DATA_TS + 1))" "$WRONG_REV" "$G_U2_DEV_ID" "$GRP_DATA_CT_TYPE" "$GRP_DATA_CT_B64")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$NEG_REV_REQ"
assert_status_4xx "18d. 错误 groupRevision 应被拒绝"
NEG_REV_STATUS="$LAST_STATUS"
NEG_REV_BODY="$LAST_BODY"
echo "INFO: neg_wrong_group_revision status=${NEG_REV_STATUS} sentRev=${WRONG_REV} expectedRev=${GRP1_REV} body=${NEG_REV_BODY}"

check_no_extra_gm() {
  local label="$1"
  local token="$2"
  local expected_cnt="$3"
  local expected_pts="$4"
  http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$token"
  assert_status 200 "18d. ${label} 复查 sync(grp1)"
  json_py '
import json, sys
d = json.loads(sys.argv[1])
exp_cnt, exp_pts, bad_id = int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
events = d.get("events", [])
gms = [e for e in events if e.get("kind") == "GROUP_MESSAGE"]
assert len(gms) == exp_cnt, f"GROUP_MESSAGE count changed: expected={exp_cnt}, got={len(gms)}, events={events}"
assert gms[-1]["pts"] == exp_pts, f"last GROUP_MESSAGE pts changed: expected={exp_pts}, got={gms[-1]}"
assert not any(e.get("payloadRef") == bad_id for e in events), f"rejected messageId leaked: {events}"
' "$expected_cnt" "$expected_pts" "$NEG_REV_ID"
}
check_no_extra_gm "u1" "$U1_TOKEN" "$((PREV_U1_GRP1_GM_COUNT + 1))" "$U1_GRP1_SENTINEL_PTS"
check_no_extra_gm "u2" "$U2_TOKEN" "$((PREV_U2_GRP1_GM_COUNT + 1))" "$U2_GRP1_SENTINEL_PTS"
pass "18d. 错误 groupRevision=${WRONG_REV} (期望 ${GRP1_REV}) 被拒绝 -> HTTP ${NEG_REV_STATUS} (${NEG_REV_BODY})，且未产生新事件"

# 19. 同账号多设备独立同步游标（device 1 与 device 2 各自维护 user_sync_points）
# 19a. u1 再登录一次拿到新 token（新 authSession），断言成功且会话不同
U1_DEV2_TOKEN="$(login_user "alex@example.com" "u1-dev2")"
[[ "$U1_DEV2_TOKEN" != "$U1_TOKEN" ]] || fail "19a. u1 第二次登录返回了与 device 1 相同的 token"
U1_SIDS="$(python3 - "$U1_TOKEN" "$U1_DEV2_TOKEN" <<'PY'
import base64, json, sys
def decode_sid(tok):
    parts = tok.split(".")
    assert len(parts) == 3, f"invalid jwt format"
    p = parts[1] + "=" * (-len(parts[1]) % 4)
    claims = json.loads(base64.urlsafe_b64decode(p.encode()).decode())
    sid = claims.get("auth_session_id") or claims.get("sid") or claims.get("authSessionId") or ""
    assert sid, f"missing session id claim in jwt: {claims}"
    return sid
s1, s2 = decode_sid(sys.argv[1]), decode_sid(sys.argv[2])
assert s1 != s2, f"expected distinct authSessionIds, got {s1} == {s2}"
print(f"{s1} {s2}")
PY
)"
read -r U1_DEV1_SID U1_DEV2_SID <<<"$U1_SIDS"
echo "INFO: u1_sessions dev1_sid=${U1_DEV1_SID} dev2_sid=${U1_DEV2_SID}"
pass "19a. u1 再次登录 POST /api/auth/login -> 200，取得独立新会话 (dev1_sid=${U1_DEV1_SID}, dev2_sid=${U1_DEV2_SID})"

# 19b. 用新会话为 u1 上传 deviceId=2 密钥（独立状态文件，不覆盖 device 1），并由 device 1 签名确认
U1_DEV2_STATE="$TMP_DIR/u1_dev2_identity.txt"
upload_device_keys "$U1_DEV2_TOKEN" "u1" 2 "$U1_DEV2_STATE" "19b. 上传 u1 deviceId=2 密钥包"
UPLOAD_DEV2_STATUS="$LAST_STATUS"
UPLOAD_DEV2_BODY="$LAST_BODY"

# 确认前 device 2 仍为 PENDING，应被 DEVICE_NOT_READY 拦截
http_req GET "/api/v2/sync" "$U1_DEV2_TOKEN"
assert_status 409 "19b. 未确认 device 2 GET /api/v2/sync"
DEV2_PENDING_CODE="$(json_py 'import json,sys; print(json.loads(sys.argv[1]).get("code",""))')"
[[ "$DEV2_PENDING_CODE" == "DEVICE_NOT_READY" ]] || fail "19b. 未确认 device 2 期望 code=DEVICE_NOT_READY，实际 ${LAST_BODY}"
DEV2_PENDING_BODY="$LAST_BODY"

write_confirm_device_java
CONFIRM_DEV2_REQ="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/ConfirmDeviceSign.java" \
  "$TMP_DIR/u1_identity.txt" "$U1_DEV2_STATE" "u1" 1 2)"
http_req POST "/api/keys/devices/2/confirm" "$U1_TOKEN" "$CONFIRM_DEV2_REQ"
assert_status_2xx "19b. POST /api/keys/devices/2/confirm (approver=1)"
CONFIRM_DEV2_STATUS="$LAST_STATUS"
CONFIRM_DEV2_BODY="$LAST_BODY"
echo "INFO: dev2_upload status=${UPLOAD_DEV2_STATUS} body=${UPLOAD_DEV2_BODY}; dev2_pending_sync=${DEV2_PENDING_BODY}; dev2_confirm status=${CONFIRM_DEV2_STATUS} body=${CONFIRM_DEV2_BODY}"
pass "19b. u1 deviceId=2 上传密钥 (HTTP ${UPLOAD_DEV2_STATUS})、确认前 409 DEVICE_NOT_READY、经 device 1 签名 POST /api/keys/devices/2/confirm -> HTTP ${CONFIRM_DEV2_STATUS} (${CONFIRM_DEV2_BODY})"

# 19c. device 1 ack 到 maxPts；device 2 ack 到较小水位（例如 2）
http_req GET "/api/v2/sync?since=0&limit=100" "$U1_TOKEN"
assert_status 200 "19c. u1 device 1 查询全量以确定 maxPts"
U1_FULL_BEFORE_19="$LAST_BODY"
U1_MAX_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
events = d.get("events", [])
assert d.get("hasMore") is False, f"expected hasMore=false in full sync, got {d}"
assert len(events) >= 3, f"expected >=3 events for u1, got {len(events)}"
mx = int(d["nextPts"])
assert mx > 2, f"expected maxPts > 2 for multi-device cursor test, got {mx}"
assert any(e["pts"] > 2 for e in events), f"expected events with pts > 2, got {events}"
print(mx)
')"
DEV2_ACK_LOW=2

http_req POST "/api/v2/sync/ack" "$U1_TOKEN" "{\"pts\":${U1_MAX_PTS}}"
assert_status 200 "19c. u1 device 1 ack maxPts=${U1_MAX_PTS}"
DEV1_ACK_BODY="$LAST_BODY"
DEV1_ACK_PTS="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["pts"])')"
[[ "$DEV1_ACK_PTS" == "$U1_MAX_PTS" ]] || fail "19c. device 1 ack 期望返回 pts=${U1_MAX_PTS}，实际 ${DEV1_ACK_BODY}"

http_req POST "/api/v2/sync/ack" "$U1_DEV2_TOKEN" "{\"pts\":${DEV2_ACK_LOW}}"
assert_status 200 "19c. u1 device 2 ack low=${DEV2_ACK_LOW}"
DEV2_ACK_BODY="$LAST_BODY"
DEV2_ACK_PTS="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["pts"])')"
[[ "$DEV2_ACK_PTS" == "$DEV2_ACK_LOW" ]] || fail "19c. device 2 ack 期望返回 pts=${DEV2_ACK_LOW}，实际 ${DEV2_ACK_BODY}"
echo "INFO: multi_device_ack maxPts=${U1_MAX_PTS} dev1_ack=${DEV1_ACK_BODY} dev2_ack=${DEV2_ACK_BODY}"
pass "19c. device 1 ack -> ${DEV1_ACK_BODY} (maxPts=${U1_MAX_PTS})，device 2 ack -> ${DEV2_ACK_BODY} (低水位=${DEV2_ACK_LOW})"

# 19d. 不带 since 拉取：device 1 应为空且 nextPts==maxPts；device 2 应全部 pts > 2 且 nextPts==maxPts
http_req GET "/api/v2/sync" "$U1_TOKEN"
assert_status 200 "19d. u1 device 1 无 since GET /api/v2/sync"
DEV1_NO_SINCE_BODY="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
mx = int(sys.argv[2])
assert d.get("nextPts") == mx, f"dev1 expected nextPts=={mx}, got {d}"
assert d.get("events") == [], f"dev1 expected empty events, got {d}"
assert d.get("hasMore") is False, f"dev1 expected hasMore=false, got {d}"
' "$U1_MAX_PTS"

http_req GET "/api/v2/sync" "$U1_DEV2_TOKEN"
assert_status 200 "19d. u1 device 2 无 since GET /api/v2/sync"
DEV2_NO_SINCE_BODY="$LAST_BODY"
DEV2_COUNT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
mx, low = int(sys.argv[2]), int(sys.argv[3])
full = json.loads(sys.argv[4])
events = d.get("events", [])
expected = [e for e in full.get("events", []) if e["pts"] > low]
assert len(events) > 0, f"dev2 expected non-empty events, got {d}"
assert all(e["pts"] > low for e in events), f"dev2 returned event with pts <= {low}: {events}"
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"dev2 pts not strictly ascending: {pts_list}"
assert d.get("nextPts") == mx, f"dev2 expected nextPts=={mx}, got {d}"
assert d.get("hasMore") is False, f"dev2 expected hasMore=false, got {d}"
exp_pts = [e["pts"] for e in expected]
assert pts_list == exp_pts, f"dev2 pts mismatch: got={pts_list}, expected={exp_pts}"
print(len(events))
' "$U1_MAX_PTS" "$DEV2_ACK_LOW" "$U1_FULL_BEFORE_19")"
echo "INFO: dev1_sync_no_since=${DEV1_NO_SINCE_BODY}"
echo "INFO: dev2_sync_no_since_count=${DEV2_COUNT} nextPts=${U1_MAX_PTS} body=${DEV2_NO_SINCE_BODY}"
pass "19d. 无 since 续拉验证独立水位：device 1 events=[] nextPts=${U1_MAX_PTS}；device 2 返回 ${DEV2_COUNT} 条且全部 pts>${DEV2_ACK_LOW}, nextPts=${U1_MAX_PTS}"

# 19e. device 2 再 ack 更小值 -> 不回退，返回其当前水位
DEV2_ACK_REGRESS="$((DEV2_ACK_LOW - 1))"
http_req POST "/api/v2/sync/ack" "$U1_DEV2_TOKEN" "{\"pts\":${DEV2_ACK_REGRESS}}"
assert_status 200 "19e. u1 device 2 ack 回退值=${DEV2_ACK_REGRESS}"
DEV2_REGRESS_BODY="$LAST_BODY"
DEV2_REGRESS_PTS="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["pts"])')"
[[ "$DEV2_REGRESS_PTS" == "$DEV2_ACK_LOW" ]] || fail "19e. device 2 ack 回退期望保持 ${DEV2_ACK_LOW}，实际 ${DEV2_REGRESS_BODY}"
echo "INFO: dev2_ack_regress sent=${DEV2_ACK_REGRESS} resp=${DEV2_REGRESS_BODY}"
pass "19e. device 2 ack 更小值 ${DEV2_ACK_REGRESS} 不回退 -> HTTP 200 (${DEV2_REGRESS_BODY})"

# 20. 群 ≥3 人类成员 O(1) GROUP_MESSAGE 哨兵扇出与接收侧 GroupCipher.decrypt 真解密
# 20a. 邀请 u3 加入 grp1 并接受邀请，断言成员数达到 u1 + u2 + u3 + bot（>=3 人类成员），记录新 memberRevision 与 targets
http_req POST "/api/chats/${GRP1_ID}/members" "$U1_TOKEN" '{"participantIds":["u3"]}'
assert_status_2xx "20a. u1 邀请 u3 加入 grp1"
GRP1_INVITE_U3_STATUS="$LAST_STATUS"
echo "INFO: grp1_invite_u3 status=${GRP1_INVITE_U3_STATUS} body=${LAST_BODY}"

http_req GET "/api/group-invitations" "$U3_TOKEN"
assert_status 200 "20a. u3 获取群邀请列表"
GRP1_U3_INVITE_ID="$(json_py '
import json, sys
items = json.loads(sys.argv[1])
grp1 = sys.argv[2]
matches = [x for x in items if x.get("chatId") == grp1 and x.get("status", "PENDING") == "PENDING"]
assert len(matches) == 1, f"expected 1 pending invite for grp1={grp1}, got {items}"
print(matches[0]["id"])
' "$GRP1_ID")"

http_req POST "/api/group-invitations/${GRP1_U3_INVITE_ID}/accept" "$U3_TOKEN"
assert_status 200 "20a. u3 接受 grp1 群邀请"
GRP1_U3_ACCEPT_STATUS="$LAST_STATUS"
GRP1_U3_ACCEPT_BODY="$LAST_BODY"
echo "INFO: grp1_u3_accept status=${GRP1_U3_ACCEPT_STATUS} body=${GRP1_U3_ACCEPT_BODY}"

http_req GET "/api/v2/conversations/${GRP1_ID}/snapshot" "$U1_TOKEN"
assert_status 200 "20a. u1 读取 u3 入群后 grp1 快照"
GRP1_SNAP_3_BODY="$LAST_BODY"
echo "INFO: grp1_snapshot_after_u3=${GRP1_SNAP_3_BODY}"
GRP1_SNAP_3_PARSED="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
prev_rev = int(sys.argv[2])
assert d.get("isGroup") is True, f"expected isGroup=true: {d}"
rev = d.get("memberRevision")
assert isinstance(rev, int) and rev > prev_rev, f"expected memberRevision > {prev_rev}, got {d}"
pids = d.get("participantUserIds", [])
for req in ("u1", "u2", "u3"):
    assert req in pids, f"expected {req} in grp1 participants: {pids}"
bots = [p for p in pids if p.startswith("bot_")]
assert len(bots) >= 1, f"expected bot in grp1 participants: {pids}"
humans = [p for p in pids if not p.startswith("bot_")]
assert len(humans) >= 3, f"expected >=3 human members: {pids}"
targets = d.get("targets", [])
t_pairs = [(t["userId"], int(t["deviceId"])) for t in targets]
assert ("u2", 1) in t_pairs and ("u3", 1) in t_pairs, f"expected u2:1 and u3:1 in targets: {targets}"
print(rev)
print(len(pids))
print(len(humans))
print(",".join(f"{u}:{d}" for u, d in t_pairs))
print("\n".join(f"{u}\t{d}" for u, d in t_pairs if not (u == "u1" and d == 1)))
' "$GRP1_REV")"
GRP1_REV_3="$(printf '%s\n' "$GRP1_SNAP_3_PARSED" | sed -n '1p')"
GRP1_MEMBER_COUNT_3="$(printf '%s\n' "$GRP1_SNAP_3_PARSED" | sed -n '2p')"
GRP1_HUMAN_COUNT_3="$(printf '%s\n' "$GRP1_SNAP_3_PARSED" | sed -n '3p')"
GRP1_TARGETS_3_STR="$(printf '%s\n' "$GRP1_SNAP_3_PARSED" | sed -n '4p')"
GRP1_SEND_TARGETS="$(printf '%s\n' "$GRP1_SNAP_3_PARSED" | sed -n '5,$p')"
pass "20a. u3 入群 grp1 成功 (invite=${GRP1_INVITE_U3_STATUS}, accept=${GRP1_U3_ACCEPT_STATUS}, members=${GRP1_MEMBER_COUNT_3} [humans=${GRP1_HUMAN_COUNT_3} + bot], memberRevision=${GRP1_REV}->${GRP1_REV_3}, targets=${GRP1_TARGETS_3_STR})"

# 记录发送前 u1/u2/u3 在 grp1 的水位
get_grp1_max_pts() {
  local token="$1"
  local label="$2"
  http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$token"
  assert_status 200 "20b前置. ${label} 读取发送前 grp1 事件水位"
  json_py '
import json, sys
events = json.loads(sys.argv[1]).get("events", [])
print(max((e["pts"] for e in events), default=0))
'
}
PREV_U1_GRP1_MAX_PTS_20="$(get_grp1_max_pts "$U1_TOKEN" "u1")"
PREV_U2_GRP1_MAX_PTS_20="$(get_grp1_max_pts "$U2_TOKEN" "u2")"
PREV_U3_GRP1_MAX_PTS_20="$(get_grp1_max_pts "$U3_TOKEN" "u3")"

# 20b. u1 为所有非发送方目标设备（覆盖 u2:1、u3:1 及 step 19 注册的 u1:2）生成同一份 SKDM（各设备独立 PREKEY 封装）-> SENDER_KEY -> GroupCipher DATA
RECIPIENTS_TSV="$TMP_DIR/grp20_recipients.tsv"
: >"$RECIPIENTS_TSV"
while IFS=$'\t' read -r t_uid t_did; do
  [[ -z "$t_uid" ]] && continue
  http_req GET "/api/keys/${t_uid}/devices/${t_did}/prekey-bundle" "$U1_TOKEN"
  assert_status 200 "20b. u1 GET /api/keys/${t_uid}/devices/${t_did}/prekey-bundle"
  json_py '
import json, sys
d = json.loads(sys.argv[1])
uid, did = sys.argv[2], int(sys.argv[3])
for k in ("registrationId", "deviceId", "identityKey", "signedPreKeyId", "signedPreKey", "signedPreKeySignature"):
    assert d.get(k) not in (None, ""), f"missing bundle field {k}: {d}"
assert int(d["deviceId"]) == did, f"deviceId mismatch for {uid}: expected {did}, got {d}"
pk_id = "" if d.get("preKeyId") is None else str(d["preKeyId"])
pk = "" if d.get("preKey") is None else str(d["preKey"])
print("\t".join([uid, str(d["registrationId"]), str(d["deviceId"]), d["identityKey"], str(d["signedPreKeyId"]), d["signedPreKey"], d["signedPreKeySignature"], pk_id, pk]))
' "$t_uid" "$t_did" >>"$RECIPIENTS_TSV"
done <<<"$GRP1_SEND_TARGETS"

write_group_encrypt_multi_java
GRP2_PLAINTEXT="sync-e2e-group-decrypt-msg-${PORT}"
GRP2_ENC_JSON="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/GroupEncryptMulti.java" \
  "$TMP_DIR/u1_identity.txt" "u1" 1 "$GRP2_PLAINTEXT" "$RECIPIENTS_TSV")"
GRP2_ENC_META="$(python3 -c '
import json, sys
d = json.loads(sys.argv[1])
print(d["distributionId"])
print(d["skdmRawBytes"])
print(d["groupCiphertextType"])
print(d["groupRawType"])
print(d["groupCiphertextBytes"])
print(len(d["skdmEnvelopes"]))
print(",".join(str(e["recipientUserId"]) + ":" + str(e["recipientDeviceId"]) + ":" + str(e["ciphertextType"]) + ":" + str(e["ciphertextBytes"]) + "B" for e in d["skdmEnvelopes"]))
' "$GRP2_ENC_JSON")"
GRP2_DIST_ID="$(printf '%s\n' "$GRP2_ENC_META" | sed -n '1p')"
GRP2_SKDM_RAW_BYTES="$(printf '%s\n' "$GRP2_ENC_META" | sed -n '2p')"
GRP2_DATA_CT_TYPE="$(printf '%s\n' "$GRP2_ENC_META" | sed -n '3p')"
GRP2_DATA_RAW_TYPE="$(printf '%s\n' "$GRP2_ENC_META" | sed -n '4p')"
GRP2_DATA_CT_BYTES="$(printf '%s\n' "$GRP2_ENC_META" | sed -n '5p')"
GRP2_SKDM_ENV_COUNT="$(printf '%s\n' "$GRP2_ENC_META" | sed -n '6p')"
GRP2_SKDM_SUMMARY="$(printf '%s\n' "$GRP2_ENC_META" | sed -n '7p')"

GRP2_SK_MSG_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
GRP2_SK_TS="$(python3 -c 'import time; print(int(time.time() * 1000))')"
GRP2_SK_REQ="$(python3 -c '
import json, sys
enc = json.loads(sys.argv[1])
mid, cid, ts, rev = sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
envs = [
    {
        "recipientUserId": e["recipientUserId"],
        "recipientDeviceId": int(e["recipientDeviceId"]),
        "ciphertextType": e["ciphertextType"],
        "ciphertext": e["ciphertext"],
    }
    for e in enc["skdmEnvelopes"]
]
assert any(e["recipientUserId"] == "u2" and e["recipientDeviceId"] == 1 and e["ciphertextType"] == "PREKEY" for e in envs), f"missing u2:1 PREKEY SKDM: {envs}"
assert any(e["recipientUserId"] == "u3" and e["recipientDeviceId"] == 1 and e["ciphertextType"] == "PREKEY" for e in envs), f"missing u3:1 PREKEY SKDM: {envs}"
print(json.dumps({
    "id": mid,
    "conversationId": cid,
    "kind": "SENDER_KEY",
    "clientTimestamp": ts,
    "groupRevision": rev,
    "attachmentIds": [],
    "envelopes": envs,
}))
' "$GRP2_ENC_JSON" "$GRP2_SK_MSG_ID" "$GRP1_ID" "$GRP2_SK_TS" "$GRP1_REV_3")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$GRP2_SK_REQ"
assert_status_2xx "20b. u1 POST /api/v2/messages (kind=SENDER_KEY, multi-recipient)"
GRP2_SK_STATUS="$LAST_STATUS"
GRP2_SK_RESP="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d.get("messageId") == sys.argv[2], f"sk messageId mismatch: {d}"
assert d.get("envelopeCount") == int(sys.argv[3]), f"expected sk envelopeCount={sys.argv[3]}, got {d}"
' "$GRP2_SK_MSG_ID" "$GRP2_SKDM_ENV_COUNT"
echo "INFO: grp2_sender_key_send status=${GRP2_SK_STATUS} body=${GRP2_SK_RESP} distId=${GRP2_DIST_ID} skdmRawBytes=${GRP2_SKDM_RAW_BYTES} envs=${GRP2_SKDM_SUMMARY}"

GRP2_DATA_MSG_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
GRP2_DATA_TS="$((GRP2_SK_TS + 1))"
GRP2_DATA_REQ="$(python3 -c '
import json, sys
enc = json.loads(sys.argv[1])
mid, cid, ts, rev = sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
ct_type = enc["groupCiphertextType"]
ct_b64 = enc["groupCiphertext"]
envs = [
    {
        "recipientUserId": e["recipientUserId"],
        "recipientDeviceId": int(e["recipientDeviceId"]),
        "ciphertextType": ct_type,
        "ciphertext": ct_b64,
    }
    for e in enc["skdmEnvelopes"]
]
print(json.dumps({
    "id": mid,
    "conversationId": cid,
    "kind": "DATA",
    "clientTimestamp": ts,
    "groupRevision": rev,
    "attachmentIds": [],
    "envelopes": envs,
}))
' "$GRP2_ENC_JSON" "$GRP2_DATA_MSG_ID" "$GRP1_ID" "$GRP2_DATA_TS" "$GRP1_REV_3")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$GRP2_DATA_REQ"
assert_status_2xx "20b. u1 POST /api/v2/messages (kind=DATA, multi-recipient)"
GRP2_DATA_STATUS="$LAST_STATUS"
GRP2_DATA_RESP="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d.get("messageId") == sys.argv[2], f"data messageId mismatch: {d}"
assert d.get("envelopeCount") == int(sys.argv[3]), f"expected data envelopeCount={sys.argv[3]}, got {d}"
' "$GRP2_DATA_MSG_ID" "$GRP2_SKDM_ENV_COUNT"
echo "INFO: grp2_data_send status=${GRP2_DATA_STATUS} body=${GRP2_DATA_RESP} ctType=${GRP2_DATA_CT_TYPE} rawType=${GRP2_DATA_RAW_TYPE} ctBytes=${GRP2_DATA_CT_BYTES} distId=${GRP2_DIST_ID}"
pass "20b. u1 在 grp1 (memberRevision=${GRP1_REV_3}) 向 ${GRP2_SKDM_ENV_COUNT} 个非发送方目标 (${GRP2_SKDM_SUMMARY}) 先发 SENDER_KEY (${GRP2_SK_STATUS}, id=${GRP2_SK_MSG_ID}) 再发 DATA (${GRP2_DATA_STATUS}, id=${GRP2_DATA_MSG_ID}, ctType=${GRP2_DATA_CT_TYPE}, ${GRP2_DATA_CT_BYTES}B)"

# 20c. u2 与 u3（以及 u1）各自 GET /api/v2/sync?conversationId=grp1 -> 断言看到同一条 GROUP_MESSAGE 哨兵（同一 pts、同一 payloadRef），O(1) 扇出
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U1_TOKEN"
assert_status 200 "20c. u1 GET /api/v2/sync (grp1)"
U1_GRP1_20_BODY="$LAST_BODY"
U1_GRP2_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, sk_id, data_id, prev_max = sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u1 grp1 pts not strictly ascending: {pts_list}"
assert not any(e.get("payloadRef") == sk_id for e in events), f"SENDER_KEY leaked into u1 sync: {events}"
matches = [e for e in events if e.get("kind") == "GROUP_MESSAGE" and e.get("conversationId") == grp1 and e.get("payloadRef") == data_id]
assert len(matches) == 1, f"u1 expected 1 GROUP_MESSAGE for {data_id}, got {matches}"
assert matches[0]["pts"] > prev_max, f"u1 GROUP_MESSAGE pts <= prev_max: {matches[0]} vs {prev_max}"
print(matches[0]["pts"])
' "$GRP1_ID" "$GRP2_SK_MSG_ID" "$GRP2_DATA_MSG_ID" "$PREV_U1_GRP1_MAX_PTS_20")"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U2_TOKEN"
assert_status 200 "20c. u2 GET /api/v2/sync (grp1)"
U2_GRP1_20_BODY="$LAST_BODY"
U2_GRP2_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, sk_id, data_id, exp_pts = sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u2 grp1 pts not strictly ascending: {pts_list}"
assert not any(e.get("payloadRef") == sk_id for e in events), f"SENDER_KEY leaked into u2 sync: {events}"
matches = [e for e in events if e.get("kind") == "GROUP_MESSAGE" and e.get("conversationId") == grp1 and e.get("payloadRef") == data_id]
assert len(matches) == 1, f"u2 expected 1 GROUP_MESSAGE for {data_id}, got {matches}"
assert matches[0]["pts"] == exp_pts, f"u2 sentinel pts mismatch: expected {exp_pts}, got {matches[0]}"
print(matches[0]["pts"])
' "$GRP1_ID" "$GRP2_SK_MSG_ID" "$GRP2_DATA_MSG_ID" "$U1_GRP2_PTS")"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U3_TOKEN"
assert_status 200 "20c. u3 GET /api/v2/sync (grp1)"
U3_GRP1_20_BODY="$LAST_BODY"
U3_GRP2_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, sk_id, data_id, exp_pts, old_pts = sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5]), int(sys.argv[6])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u3 grp1 pts not strictly ascending: {pts_list}"
assert not any(e.get("payloadRef") == sk_id for e in events), f"SENDER_KEY leaked into u3 sync: {events}"
assert not any(e.get("pts") == old_pts for e in events), f"u3 leaked pre-join GROUP_MESSAGE pts={old_pts}: {events}"
matches = [e for e in events if e.get("kind") == "GROUP_MESSAGE" and e.get("conversationId") == grp1 and e.get("payloadRef") == data_id]
assert len(matches) == 1, f"u3 expected 1 GROUP_MESSAGE for {data_id}, got {matches}"
assert matches[0]["pts"] == exp_pts, f"u3 sentinel pts mismatch: expected {exp_pts}, got {matches[0]}"
print(matches[0]["pts"])
' "$GRP1_ID" "$GRP2_SK_MSG_ID" "$GRP2_DATA_MSG_ID" "$U1_GRP2_PTS" "$U1_GRP1_SENTINEL_PTS")"
echo "INFO: u1_grp1_20=${U1_GRP1_20_BODY}"
echo "INFO: u2_grp1_20=${U2_GRP1_20_BODY}"
echo "INFO: u3_grp1_20=${U3_GRP1_20_BODY}"
pass "20c. ≥3 人类成员 O(1) 扇出验证通过：u1/u2/u3 均看到同一条 GROUP_MESSAGE 哨兵 (pts=${U2_GRP2_PTS}, payloadRef=${GRP2_DATA_MSG_ID}，u3 未见入群前 pts=${U1_GRP1_SENTINEL_PTS}，SENDER_KEY 未写同步事件)"

# 20d. u2 接收侧真解密：GET /api/v2/inbox 取 SKDM 与 DATA 信封 -> GroupSessionBuilder.process -> GroupCipher.decrypt -> 断言明文一致
write_group_decrypt_java
http_req GET "/api/v2/inbox?limit=100" "$U2_TOKEN"
assert_status 200 "20d. u2 GET /api/v2/inbox"
U2_GRP_INBOX_FIELDS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
sk_mid, data_mid, grp1 = sys.argv[2], sys.argv[3], sys.argv[4]
envs = d.get("envelopes", [])
sk_matches = [e for e in envs if e.get("messageId") == sk_mid and e.get("conversationId") == grp1]
data_matches = [e for e in envs if e.get("messageId") == data_mid and e.get("conversationId") == grp1]
assert len(sk_matches) == 1, f"u2 expected 1 SKDM envelope for {sk_mid}, got {len(sk_matches)}: {envs}"
assert len(data_matches) == 1, f"u2 expected 1 DATA envelope for {data_mid}, got {len(data_matches)}: {envs}"
sk_e, data_e = sk_matches[0], data_matches[0]
assert sk_e.get("kind") == "SENDER_KEY" and sk_e.get("ciphertextType") in ("PREKEY", "SIGNAL"), f"unexpected u2 SKDM envelope: {sk_e}"
assert data_e.get("kind") == "DATA" and data_e.get("ciphertextType") == "SENDER_KEY", f"unexpected u2 DATA envelope: {data_e}"
assert sk_e.get("senderUserId") == "u1" and int(sk_e.get("senderDeviceId")) == 1, f"unexpected u2 SKDM sender: {sk_e}"
assert data_e.get("senderUserId") == "u1" and int(data_e.get("senderDeviceId")) == 1, f"unexpected u2 DATA sender: {data_e}"
print(sk_e["envelopeId"])
print(sk_e["ciphertextType"])
print(sk_e["ciphertext"])
print(data_e["envelopeId"])
print(data_e["ciphertext"])
' "$GRP2_SK_MSG_ID" "$GRP2_DATA_MSG_ID" "$GRP1_ID")"
U2_SK_ENV_ID="$(printf '%s\n' "$U2_GRP_INBOX_FIELDS" | sed -n '1p')"
U2_SK_CT_TYPE="$(printf '%s\n' "$U2_GRP_INBOX_FIELDS" | sed -n '2p')"
U2_SK_CT_B64="$(printf '%s\n' "$U2_GRP_INBOX_FIELDS" | sed -n '3p')"
U2_DATA_ENV_ID="$(printf '%s\n' "$U2_GRP_INBOX_FIELDS" | sed -n '4p')"
U2_DATA_CT_B64="$(printf '%s\n' "$U2_GRP_INBOX_FIELDS" | sed -n '5p')"

U2_GRP_DEC_JSON="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/GroupDecrypt.java" \
  "$TMP_DIR/u2_identity.txt" "u1" 1 "$U2_SK_CT_TYPE" "$U2_SK_CT_B64" "$U2_DATA_CT_B64")"
echo "INFO: u2_group_decrypted=${U2_GRP_DEC_JSON} skEnvId=${U2_SK_ENV_ID} dataEnvId=${U2_DATA_ENV_ID}"
U2_GRP_DEC_META="$(python3 -c '
import json, sys
d = json.loads(sys.argv[1])
exp_pt, exp_dist = sys.argv[2], sys.argv[3]
actual_pt = d.get("plaintext")
actual_dist = d.get("distributionId")
assert actual_pt == exp_pt, f"u2 group plaintext mismatch: expected={exp_pt!r}, got={actual_pt!r}"
assert actual_dist == exp_dist, f"u2 distributionId mismatch: expected={exp_dist}, got={actual_dist}"
print(d["plaintext"])
print(d["plaintextBytes"])
print(d["preKeyIdUsed"])
' "$U2_GRP_DEC_JSON" "$GRP2_PLAINTEXT" "$GRP2_DIST_ID")"
U2_GRP_DEC_PT="$(printf '%s\n' "$U2_GRP_DEC_META" | sed -n '1p')"
U2_GRP_DEC_BYTES="$(printf '%s\n' "$U2_GRP_DEC_META" | sed -n '2p')"
U2_GRP_DEC_PKID="$(printf '%s\n' "$U2_GRP_DEC_META" | sed -n '3p')"
pass "20d. u2 接收侧 GroupCipher.decrypt 真解密成功 (skdmCtType=${U2_SK_CT_TYPE}, preKeyId=${U2_GRP_DEC_PKID}, distId=${GRP2_DIST_ID}, plaintext=\"${U2_GRP_DEC_PT}\", bytes=${U2_GRP_DEC_BYTES})"

# 20e. u3 收件箱存在属于 u3 的独立 SKDM 信封（ciphertextType=PREKEY，且密文不同于 u2），并用 GroupDecrypt 真解密验证
http_req GET "/api/v2/inbox?limit=100" "$U3_TOKEN"
assert_status 200 "20e. u3 GET /api/v2/inbox"
U3_GRP_INBOX_FIELDS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
sk_mid, data_mid, grp1, u2_sk_ct = sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5]
envs = d.get("envelopes", [])
sk_matches = [e for e in envs if e.get("messageId") == sk_mid and e.get("conversationId") == grp1]
data_matches = [e for e in envs if e.get("messageId") == data_mid and e.get("conversationId") == grp1]
assert len(sk_matches) == 1, f"u3 expected 1 SKDM envelope for {sk_mid}, got {len(sk_matches)}: {envs}"
assert len(data_matches) == 1, f"u3 expected 1 DATA envelope for {data_mid}, got {len(data_matches)}: {envs}"
sk_e, data_e = sk_matches[0], data_matches[0]
assert sk_e.get("kind") == "SENDER_KEY" and sk_e.get("ciphertextType") == "PREKEY", f"unexpected u3 SKDM envelope: {sk_e}"
assert sk_e.get("ciphertext") != u2_sk_ct, f"u3 SKDM ciphertext should differ from u2 SKDM ciphertext"
assert data_e.get("kind") == "DATA" and data_e.get("ciphertextType") == "SENDER_KEY", f"unexpected u3 DATA envelope: {data_e}"
print(sk_e["envelopeId"])
print(sk_e["ciphertextType"])
print(sk_e["ciphertext"])
print(data_e["envelopeId"])
print(data_e["ciphertext"])
' "$GRP2_SK_MSG_ID" "$GRP2_DATA_MSG_ID" "$GRP1_ID" "$U2_SK_CT_B64")"
U3_SK_ENV_ID="$(printf '%s\n' "$U3_GRP_INBOX_FIELDS" | sed -n '1p')"
U3_SK_CT_TYPE="$(printf '%s\n' "$U3_GRP_INBOX_FIELDS" | sed -n '2p')"
U3_SK_CT_B64="$(printf '%s\n' "$U3_GRP_INBOX_FIELDS" | sed -n '3p')"
U3_DATA_ENV_ID="$(printf '%s\n' "$U3_GRP_INBOX_FIELDS" | sed -n '4p')"
U3_DATA_CT_B64="$(printf '%s\n' "$U3_GRP_INBOX_FIELDS" | sed -n '5p')"

U3_GRP_DEC_JSON="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/GroupDecrypt.java" \
  "$TMP_DIR/u3_identity.txt" "u1" 1 "$U3_SK_CT_TYPE" "$U3_SK_CT_B64" "$U3_DATA_CT_B64")"
echo "INFO: u3_group_decrypted=${U3_GRP_DEC_JSON} skEnvId=${U3_SK_ENV_ID} dataEnvId=${U3_DATA_ENV_ID}"
U3_GRP_DEC_META="$(python3 -c '
import json, sys
d = json.loads(sys.argv[1])
exp_pt, exp_dist = sys.argv[2], sys.argv[3]
actual_pt = d.get("plaintext")
actual_dist = d.get("distributionId")
assert actual_pt == exp_pt, f"u3 group plaintext mismatch: expected={exp_pt!r}, got={actual_pt!r}"
assert actual_dist == exp_dist, f"u3 distributionId mismatch: expected={exp_dist}, got={actual_dist}"
print(d["plaintext"])
print(d["plaintextBytes"])
print(d["preKeyIdUsed"])
' "$U3_GRP_DEC_JSON" "$GRP2_PLAINTEXT" "$GRP2_DIST_ID")"
U3_GRP_DEC_PT="$(printf '%s\n' "$U3_GRP_DEC_META" | sed -n '1p')"
U3_GRP_DEC_BYTES="$(printf '%s\n' "$U3_GRP_DEC_META" | sed -n '2p')"
U3_GRP_DEC_PKID="$(printf '%s\n' "$U3_GRP_DEC_META" | sed -n '3p')"
pass "20e. u3 收件箱独立 SKDM 存在且 GroupCipher.decrypt 真解密成功 (skEnvId=${U3_SK_ENV_ID}, ctType=${U3_SK_CT_TYPE}, preKeyId=${U3_GRP_DEC_PKID}, distId=${GRP2_DIST_ID}, plaintext=\"${U3_GRP_DEC_PT}\", bytes=${U3_GRP_DEC_BYTES})"

# 21. C3：群内 ≥3 设备同群、同账号双设备（u3:1 与 u3:2）各自持有独立 SKDM 且共享同一 GROUP_MESSAGE 哨兵
# 21a. 给 u3 注册第二设备（deviceId=2）：再登录 u3 拿新会话 -> 上传密钥（u3_dev2_identity.txt）-> 由 u3 device 1 私钥签名确认 -> 断言 200
U3_DEV2_TOKEN="$(login_user "bob@example.com" "u3-dev2")"
[[ "$U3_DEV2_TOKEN" != "$U3_TOKEN" ]] || fail "21a. u3 第二次登录返回了与 device 1 相同的 token"
U3_SIDS="$(python3 - "$U3_TOKEN" "$U3_DEV2_TOKEN" <<'PY'
import base64, json, sys
def decode_sid(tok):
    parts = tok.split(".")
    assert len(parts) == 3, "invalid jwt format"
    p = parts[1] + "=" * (-len(parts[1]) % 4)
    claims = json.loads(base64.urlsafe_b64decode(p.encode()).decode())
    sid = claims.get("auth_session_id") or claims.get("sid") or claims.get("authSessionId") or ""
    assert sid, f"missing session id claim in jwt: {claims}"
    return sid
s1, s2 = decode_sid(sys.argv[1]), decode_sid(sys.argv[2])
assert s1 != s2, f"expected distinct authSessionIds for u3, got {s1} == {s2}"
print(f"{s1} {s2}")
PY
)"
read -r U3_DEV1_SID U3_DEV2_SID <<<"$U3_SIDS"
echo "INFO: u3_sessions dev1_sid=${U3_DEV1_SID} dev2_sid=${U3_DEV2_SID}"

U3_DEV2_STATE="$TMP_DIR/u3_dev2_identity.txt"
upload_device_keys "$U3_DEV2_TOKEN" "u3" 2 "$U3_DEV2_STATE" "21a. 上传 u3 deviceId=2 密钥包"
U3_UPLOAD_DEV2_STATUS="$LAST_STATUS"
U3_UPLOAD_DEV2_BODY="$LAST_BODY"

# 确认前 u3 device 2 仍为 PENDING，应被 409 DEVICE_NOT_READY 拦截
http_req GET "/api/v2/sync" "$U3_DEV2_TOKEN"
assert_status 409 "21a. 未确认 u3 device 2 GET /api/v2/sync"
U3_DEV2_PENDING_CODE="$(json_py 'import json,sys; print(json.loads(sys.argv[1]).get("code",""))')"
[[ "$U3_DEV2_PENDING_CODE" == "DEVICE_NOT_READY" ]] || fail "21a. 未确认 u3 device 2 期望 code=DEVICE_NOT_READY，实际 ${LAST_BODY}"
U3_DEV2_PENDING_BODY="$LAST_BODY"

write_confirm_device_java
U3_CONFIRM_DEV2_REQ="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/ConfirmDeviceSign.java" \
  "$TMP_DIR/u3_identity.txt" "$U3_DEV2_STATE" "u3" 1 2)"
http_req POST "/api/keys/devices/2/confirm" "$U3_TOKEN" "$U3_CONFIRM_DEV2_REQ"
assert_status 200 "21a. u3 POST /api/keys/devices/2/confirm (approver=1)"
U3_CONFIRM_DEV2_STATUS="$LAST_STATUS"
U3_CONFIRM_DEV2_BODY="$LAST_BODY"
echo "INFO: u3_dev2_upload status=${U3_UPLOAD_DEV2_STATUS} body=${U3_UPLOAD_DEV2_BODY}; u3_dev2_pending_sync=${U3_DEV2_PENDING_BODY}; u3_dev2_confirm status=${U3_CONFIRM_DEV2_STATUS} body=${U3_CONFIRM_DEV2_BODY}"
pass "21a. u3 deviceId=2 新会话 (dev1_sid=${U3_DEV1_SID}, dev2_sid=${U3_DEV2_SID}) 上传密钥 (${U3_UPLOAD_DEV2_STATUS})、确认前 409 DEVICE_NOT_READY、经 u3 device 1 签名确认 -> HTTP ${U3_CONFIRM_DEV2_STATUS} (${U3_CONFIRM_DEV2_BODY})"

# 21b. u1 再发一条群消息（SENDER_KEY + DATA），envelopes 覆盖当前 targets 全部设备（含 u1:2、u2:1、u3:1、u3:2）
http_req GET "/api/v2/conversations/${GRP1_ID}/snapshot" "$U1_TOKEN"
assert_status 200 "21b. u1 读取 u3:2 确认后 grp1 快照"
GRP1_SNAP_21_BODY="$LAST_BODY"
echo "INFO: grp1_snapshot_after_u3_dev2=${GRP1_SNAP_21_BODY}"
GRP1_SNAP_21_PARSED="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d.get("isGroup") is True, f"expected isGroup=true: {d}"
rev = d.get("memberRevision")
assert isinstance(rev, int) and rev >= 1, f"invalid memberRevision: {d}"
targets = d.get("targets", [])
t_pairs = [(t["userId"], int(t["deviceId"])) for t in targets]
for req in (("u1", 2), ("u2", 1), ("u3", 1), ("u3", 2)):
    assert req in t_pairs, f"expected {req[0]}:{req[1]} in grp1 targets: {targets}"
send_pairs = [(u, d_id) for u, d_id in t_pairs if not (u == "u1" and d_id == 1)]
print(rev)
print(len(send_pairs))
print(",".join(f"{u}:{d_id}" for u, d_id in t_pairs))
print("\n".join(f"{u}\t{d_id}" for u, d_id in send_pairs))
')"
GRP1_REV_21="$(printf '%s\n' "$GRP1_SNAP_21_PARSED" | sed -n '1p')"
GRP1_TARGET_COUNT_21="$(printf '%s\n' "$GRP1_SNAP_21_PARSED" | sed -n '2p')"
GRP1_TARGETS_21_STR="$(printf '%s\n' "$GRP1_SNAP_21_PARSED" | sed -n '3p')"
GRP1_SEND_TARGETS_21="$(printf '%s\n' "$GRP1_SNAP_21_PARSED" | sed -n '4,$p')"

PREV_U1_GRP1_MAX_PTS_21="$(get_grp1_max_pts "$U1_TOKEN" "u1")"
PREV_U3D1_GRP1_MAX_PTS_21="$(get_grp1_max_pts "$U3_TOKEN" "u3:1")"

RECIPIENTS_21_TSV="$TMP_DIR/grp21_recipients.tsv"
: >"$RECIPIENTS_21_TSV"
while IFS=$'\t' read -r t_uid t_did; do
  [[ -z "$t_uid" ]] && continue
  http_req GET "/api/keys/${t_uid}/devices/${t_did}/prekey-bundle" "$U1_TOKEN"
  assert_status 200 "21b. u1 GET /api/keys/${t_uid}/devices/${t_did}/prekey-bundle"
  json_py '
import json, sys
d = json.loads(sys.argv[1])
uid, did = sys.argv[2], int(sys.argv[3])
for k in ("registrationId", "deviceId", "identityKey", "signedPreKeyId", "signedPreKey", "signedPreKeySignature"):
    assert d.get(k) not in (None, ""), f"missing bundle field {k}: {d}"
assert int(d["deviceId"]) == did, f"deviceId mismatch for {uid}: expected {did}, got {d}"
pk_id = "" if d.get("preKeyId") is None else str(d["preKeyId"])
pk = "" if d.get("preKey") is None else str(d["preKey"])
print("\t".join([uid, str(d["registrationId"]), str(d["deviceId"]), d["identityKey"], str(d["signedPreKeyId"]), d["signedPreKey"], d["signedPreKeySignature"], pk_id, pk]))
' "$t_uid" "$t_did" >>"$RECIPIENTS_21_TSV"
done <<<"$GRP1_SEND_TARGETS_21"

write_group_encrypt_multi_java
GRP3_PLAINTEXT="sync-e2e-multidev-skdm-msg-${PORT}"
GRP3_ENC_JSON="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/GroupEncryptMulti.java" \
  "$TMP_DIR/u1_identity.txt" "u1" 1 "$GRP3_PLAINTEXT" "$RECIPIENTS_21_TSV")"
GRP3_ENC_META="$(python3 -c '
import json, sys
d = json.loads(sys.argv[1])
print(d["distributionId"])
print(d["skdmRawBytes"])
print(d["groupCiphertextType"])
print(d["groupRawType"])
print(d["groupCiphertextBytes"])
print(len(d["skdmEnvelopes"]))
print(",".join(str(e["recipientUserId"]) + ":" + str(e["recipientDeviceId"]) + ":" + str(e["ciphertextType"]) + ":" + str(e["ciphertextBytes"]) + "B" for e in d["skdmEnvelopes"]))
' "$GRP3_ENC_JSON")"
GRP3_DIST_ID="$(printf '%s\n' "$GRP3_ENC_META" | sed -n '1p')"
GRP3_SKDM_RAW_BYTES="$(printf '%s\n' "$GRP3_ENC_META" | sed -n '2p')"
GRP3_DATA_CT_TYPE="$(printf '%s\n' "$GRP3_ENC_META" | sed -n '3p')"
GRP3_DATA_RAW_TYPE="$(printf '%s\n' "$GRP3_ENC_META" | sed -n '4p')"
GRP3_DATA_CT_BYTES="$(printf '%s\n' "$GRP3_ENC_META" | sed -n '5p')"
GRP3_SKDM_ENV_COUNT="$(printf '%s\n' "$GRP3_ENC_META" | sed -n '6p')"
GRP3_SKDM_SUMMARY="$(printf '%s\n' "$GRP3_ENC_META" | sed -n '7p')"
[[ "$GRP3_SKDM_ENV_COUNT" == "$GRP1_TARGET_COUNT_21" ]] || fail "21b. SKDM envelope 数 (${GRP3_SKDM_ENV_COUNT}) != 目标数 (${GRP1_TARGET_COUNT_21})"

GRP3_SK_MSG_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
GRP3_SK_TS="$(python3 -c 'import time; print(int(time.time() * 1000))')"
GRP3_SK_REQ="$(python3 -c '
import json, sys
enc = json.loads(sys.argv[1])
mid, cid, ts, rev = sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
envs = [
    {
        "recipientUserId": e["recipientUserId"],
        "recipientDeviceId": int(e["recipientDeviceId"]),
        "ciphertextType": e["ciphertextType"],
        "ciphertext": e["ciphertext"],
    }
    for e in enc["skdmEnvelopes"]
]
for uid, did in (("u1", 2), ("u2", 1), ("u3", 1), ("u3", 2)):
    assert any(e["recipientUserId"] == uid and e["recipientDeviceId"] == did and e["ciphertextType"] == "PREKEY" for e in envs), f"missing {uid}:{did} PREKEY SKDM: {envs}"
print(json.dumps({
    "id": mid,
    "conversationId": cid,
    "kind": "SENDER_KEY",
    "clientTimestamp": ts,
    "groupRevision": rev,
    "attachmentIds": [],
    "envelopes": envs,
}))
' "$GRP3_ENC_JSON" "$GRP3_SK_MSG_ID" "$GRP1_ID" "$GRP3_SK_TS" "$GRP1_REV_21")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$GRP3_SK_REQ"
assert_status 202 "21b. u1 POST /api/v2/messages (kind=SENDER_KEY, all targets incl u3:2)"
GRP3_SK_STATUS="$LAST_STATUS"
GRP3_SK_RESP="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d.get("messageId") == sys.argv[2], f"sk messageId mismatch: {d}"
assert d.get("envelopeCount") == int(sys.argv[3]), f"expected sk envelopeCount={sys.argv[3]}, got {d}"
' "$GRP3_SK_MSG_ID" "$GRP1_TARGET_COUNT_21"
echo "INFO: grp3_sender_key_send status=${GRP3_SK_STATUS} body=${GRP3_SK_RESP} distId=${GRP3_DIST_ID} skdmRawBytes=${GRP3_SKDM_RAW_BYTES} envs=${GRP3_SKDM_SUMMARY}"

GRP3_DATA_MSG_ID="msg_$(python3 -c 'import secrets; print(secrets.token_hex(8))')"
GRP3_DATA_TS="$((GRP3_SK_TS + 1))"
GRP3_DATA_REQ="$(python3 -c '
import json, sys
enc = json.loads(sys.argv[1])
mid, cid, ts, rev = sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
ct_type = enc["groupCiphertextType"]
ct_b64 = enc["groupCiphertext"]
envs = [
    {
        "recipientUserId": e["recipientUserId"],
        "recipientDeviceId": int(e["recipientDeviceId"]),
        "ciphertextType": ct_type,
        "ciphertext": ct_b64,
    }
    for e in enc["skdmEnvelopes"]
]
print(json.dumps({
    "id": mid,
    "conversationId": cid,
    "kind": "DATA",
    "clientTimestamp": ts,
    "groupRevision": rev,
    "attachmentIds": [],
    "envelopes": envs,
}))
' "$GRP3_ENC_JSON" "$GRP3_DATA_MSG_ID" "$GRP1_ID" "$GRP3_DATA_TS" "$GRP1_REV_21")"
http_req POST "/api/v2/messages" "$U1_TOKEN" "$GRP3_DATA_REQ"
assert_status 202 "21b. u1 POST /api/v2/messages (kind=DATA, all targets incl u3:2)"
GRP3_DATA_STATUS="$LAST_STATUS"
GRP3_DATA_RESP="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d.get("messageId") == sys.argv[2], f"data messageId mismatch: {d}"
assert d.get("envelopeCount") == int(sys.argv[3]), f"expected data envelopeCount={sys.argv[3]}, got {d}"
' "$GRP3_DATA_MSG_ID" "$GRP1_TARGET_COUNT_21"
echo "INFO: grp3_data_send status=${GRP3_DATA_STATUS} body=${GRP3_DATA_RESP} ctType=${GRP3_DATA_CT_TYPE} rawType=${GRP3_DATA_RAW_TYPE} ctBytes=${GRP3_DATA_CT_BYTES} distId=${GRP3_DIST_ID}"
pass "21b. u1 在 grp1 (memberRevision=${GRP1_REV_21}, targets=${GRP1_TARGETS_21_STR}) 向全部 ${GRP1_TARGET_COUNT_21} 个目标 (${GRP3_SKDM_SUMMARY}) 先发 SENDER_KEY (${GRP3_SK_STATUS}, id=${GRP3_SK_MSG_ID}, envelopeCount=${GRP1_TARGET_COUNT_21}) 再发 DATA (${GRP3_DATA_STATUS}, id=${GRP3_DATA_MSG_ID}, envelopeCount=${GRP1_TARGET_COUNT_21}, ctType=${GRP3_DATA_CT_TYPE}, ${GRP3_DATA_CT_BYTES}B)"

# 21c. u3:1 与 u3:2 各自 GET /api/v2/inbox -> 各自存在属于本设备的 PREKEY SKDM 信封（envelopeId 不同、密文不同），并各自 GroupDecrypt 解出同一明文
write_group_decrypt_java
http_req GET "/api/v2/inbox?limit=100" "$U3_TOKEN"
assert_status 200 "21c. u3 device 1 GET /api/v2/inbox"
U3D1_GRP3_INBOX_FIELDS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
sk_mid, data_mid, grp1 = sys.argv[2], sys.argv[3], sys.argv[4]
envs = d.get("envelopes", [])
sk_matches = [e for e in envs if e.get("messageId") == sk_mid and e.get("conversationId") == grp1]
data_matches = [e for e in envs if e.get("messageId") == data_mid and e.get("conversationId") == grp1]
assert len(sk_matches) == 1, f"u3:1 expected 1 SKDM envelope for {sk_mid}, got {len(sk_matches)}: {envs}"
assert len(data_matches) == 1, f"u3:1 expected 1 DATA envelope for {data_mid}, got {len(data_matches)}: {envs}"
sk_e, data_e = sk_matches[0], data_matches[0]
assert sk_e.get("kind") == "SENDER_KEY" and sk_e.get("ciphertextType") == "PREKEY", f"unexpected u3:1 SKDM envelope: {sk_e}"
assert data_e.get("kind") == "DATA" and data_e.get("ciphertextType") == "SENDER_KEY", f"unexpected u3:1 DATA envelope: {data_e}"
assert sk_e.get("senderUserId") == "u1" and int(sk_e.get("senderDeviceId")) == 1, f"unexpected u3:1 SKDM sender: {sk_e}"
assert data_e.get("senderUserId") == "u1" and int(data_e.get("senderDeviceId")) == 1, f"unexpected u3:1 DATA sender: {data_e}"
print(sk_e["envelopeId"])
print(sk_e["ciphertextType"])
print(sk_e["ciphertext"])
print(data_e["envelopeId"])
print(data_e["ciphertext"])
' "$GRP3_SK_MSG_ID" "$GRP3_DATA_MSG_ID" "$GRP1_ID")"
U3D1_SK_ENV_ID="$(printf '%s\n' "$U3D1_GRP3_INBOX_FIELDS" | sed -n '1p')"
U3D1_SK_CT_TYPE="$(printf '%s\n' "$U3D1_GRP3_INBOX_FIELDS" | sed -n '2p')"
U3D1_SK_CT_B64="$(printf '%s\n' "$U3D1_GRP3_INBOX_FIELDS" | sed -n '3p')"
U3D1_DATA_ENV_ID="$(printf '%s\n' "$U3D1_GRP3_INBOX_FIELDS" | sed -n '4p')"
U3D1_DATA_CT_B64="$(printf '%s\n' "$U3D1_GRP3_INBOX_FIELDS" | sed -n '5p')"

http_req GET "/api/v2/inbox?limit=100" "$U3_DEV2_TOKEN"
assert_status 200 "21c. u3 device 2 GET /api/v2/inbox"
U3D2_GRP3_INBOX_FIELDS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
sk_mid, data_mid, grp1, d1_sk_id, d1_sk_ct, d1_data_id, d1_data_ct = sys.argv[2:9]
envs = d.get("envelopes", [])
sk_matches = [e for e in envs if e.get("messageId") == sk_mid and e.get("conversationId") == grp1]
data_matches = [e for e in envs if e.get("messageId") == data_mid and e.get("conversationId") == grp1]
assert len(sk_matches) == 1, f"u3:2 expected 1 SKDM envelope for {sk_mid}, got {len(sk_matches)}: {envs}"
assert len(data_matches) == 1, f"u3:2 expected 1 DATA envelope for {data_mid}, got {len(data_matches)}: {envs}"
sk_e, data_e = sk_matches[0], data_matches[0]
assert sk_e.get("kind") == "SENDER_KEY" and sk_e.get("ciphertextType") == "PREKEY", f"unexpected u3:2 SKDM envelope: {sk_e}"
assert data_e.get("kind") == "DATA" and data_e.get("ciphertextType") == "SENDER_KEY", f"unexpected u3:2 DATA envelope: {data_e}"
assert sk_e.get("senderUserId") == "u1" and int(sk_e.get("senderDeviceId")) == 1, f"unexpected u3:2 SKDM sender: {sk_e}"
assert data_e.get("senderUserId") == "u1" and int(data_e.get("senderDeviceId")) == 1, f"unexpected u3:2 DATA sender: {data_e}"
assert sk_e["envelopeId"] != d1_sk_id, f"u3:2 SKDM envelopeId matched u3:1: {d1_sk_id}"
assert sk_e["ciphertext"] != d1_sk_ct, f"u3:2 SKDM ciphertext matched u3:1"
assert data_e["envelopeId"] != d1_data_id, f"u3:2 DATA envelopeId matched u3:1: {d1_data_id}"
assert data_e["ciphertext"] == d1_data_ct, f"u3:2 DATA ciphertext should match u3:1 shared group ciphertext"
print(sk_e["envelopeId"])
print(sk_e["ciphertextType"])
print(sk_e["ciphertext"])
print(data_e["envelopeId"])
print(data_e["ciphertext"])
' "$GRP3_SK_MSG_ID" "$GRP3_DATA_MSG_ID" "$GRP1_ID" "$U3D1_SK_ENV_ID" "$U3D1_SK_CT_B64" "$U3D1_DATA_ENV_ID" "$U3D1_DATA_CT_B64")"
U3D2_SK_ENV_ID="$(printf '%s\n' "$U3D2_GRP3_INBOX_FIELDS" | sed -n '1p')"
U3D2_SK_CT_TYPE="$(printf '%s\n' "$U3D2_GRP3_INBOX_FIELDS" | sed -n '2p')"
U3D2_SK_CT_B64="$(printf '%s\n' "$U3D2_GRP3_INBOX_FIELDS" | sed -n '3p')"
U3D2_DATA_ENV_ID="$(printf '%s\n' "$U3D2_GRP3_INBOX_FIELDS" | sed -n '4p')"
U3D2_DATA_CT_B64="$(printf '%s\n' "$U3D2_GRP3_INBOX_FIELDS" | sed -n '5p')"

U3D1_GRP3_DEC_JSON="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/GroupDecrypt.java" \
  "$TMP_DIR/u3_identity.txt" "u1" 1 "$U3D1_SK_CT_TYPE" "$U3D1_SK_CT_B64" "$U3D1_DATA_CT_B64")"
U3D2_GRP3_DEC_JSON="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/GroupDecrypt.java" \
  "$U3_DEV2_STATE" "u1" 1 "$U3D2_SK_CT_TYPE" "$U3D2_SK_CT_B64" "$U3D2_DATA_CT_B64")"
echo "INFO: u3_dev1_group_decrypted=${U3D1_GRP3_DEC_JSON} skEnvId=${U3D1_SK_ENV_ID} dataEnvId=${U3D1_DATA_ENV_ID}"
echo "INFO: u3_dev2_group_decrypted=${U3D2_GRP3_DEC_JSON} skEnvId=${U3D2_SK_ENV_ID} dataEnvId=${U3D2_DATA_ENV_ID}"

check_grp3_dec() {
  local label="$1"
  local dec_json="$2"
  python3 -c '
import json, sys
label, raw, exp_pt, exp_dist = sys.argv[1:5]
d = json.loads(raw)
actual_pt = d.get("plaintext")
actual_dist = d.get("distributionId")
assert actual_pt == exp_pt, f"{label} plaintext mismatch: expected={exp_pt!r}, got={actual_pt!r}"
assert actual_dist == exp_dist, f"{label} distributionId mismatch: expected={exp_dist}, got={actual_dist}"
print(d["plaintext"])
print(d["plaintextBytes"])
print(d["preKeyIdUsed"])
' "$label" "$dec_json" "$GRP3_PLAINTEXT" "$GRP3_DIST_ID"
}
U3D1_DEC_META="$(check_grp3_dec "u3:1" "$U3D1_GRP3_DEC_JSON")"
U3D1_DEC_PT="$(printf '%s\n' "$U3D1_DEC_META" | sed -n '1p')"
U3D1_DEC_BYTES="$(printf '%s\n' "$U3D1_DEC_META" | sed -n '2p')"
U3D1_DEC_PKID="$(printf '%s\n' "$U3D1_DEC_META" | sed -n '3p')"

U3D2_DEC_META="$(check_grp3_dec "u3:2" "$U3D2_GRP3_DEC_JSON")"
U3D2_DEC_PT="$(printf '%s\n' "$U3D2_DEC_META" | sed -n '1p')"
U3D2_DEC_BYTES="$(printf '%s\n' "$U3D2_DEC_META" | sed -n '2p')"
U3D2_DEC_PKID="$(printf '%s\n' "$U3D2_DEC_META" | sed -n '3p')"
[[ "$U3D1_DEC_PT" == "$U3D2_DEC_PT" && "$U3D1_DEC_PT" == "$GRP3_PLAINTEXT" ]] || fail "21c. u3:1 与 u3:2 解密明文不一致"
pass "21c. u3:1 与 u3:2 各自持有独立 PREKEY SKDM（u3:1 skEnvId=${U3D1_SK_ENV_ID} preKeyId=${U3D1_DEC_PKID}; u3:2 skEnvId=${U3D2_SK_ENV_ID} preKeyId=${U3D2_DEC_PKID}，envelopeId 与密文均不同），GroupDecrypt 均解出同一明文 \"${U3D2_DEC_PT}\" (${U3D2_DEC_BYTES}B, distId=${GRP3_DIST_ID})"

# 21d. 断言 u3:2 的 sync（不带 since）也看到该 GROUP_MESSAGE 哨兵（与 u1/u3:1 同 pts，且仅 1 条而非每设备一份）
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U1_TOKEN"
assert_status 200 "21d. u1 GET /api/v2/sync (grp1)"
U1_GRP1_21_BODY="$LAST_BODY"
U1_GRP3_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, sk_id, data_id, prev_max = sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u1 grp1 pts not strictly ascending: {pts_list}"
assert not any(e.get("payloadRef") == sk_id for e in events), f"SENDER_KEY leaked into u1 sync: {events}"
matches = [e for e in events if e.get("kind") == "GROUP_MESSAGE" and e.get("conversationId") == grp1 and e.get("payloadRef") == data_id]
assert len(matches) == 1, f"u1 expected 1 GROUP_MESSAGE for {data_id}, got {matches}"
assert matches[0]["pts"] > prev_max, f"u1 GROUP_MESSAGE pts <= prev_max: {matches[0]} vs {prev_max}"
print(matches[0]["pts"])
' "$GRP1_ID" "$GRP3_SK_MSG_ID" "$GRP3_DATA_MSG_ID" "$PREV_U1_GRP1_MAX_PTS_21")"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U3_TOKEN"
assert_status 200 "21d. u3 device 1 GET /api/v2/sync (grp1)"
U3D1_GRP1_21_BODY="$LAST_BODY"
U3D1_GRP3_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, sk_id, data_id, exp_pts, prev_max = sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5]), int(sys.argv[6])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u3:1 grp1 pts not strictly ascending: {pts_list}"
assert not any(e.get("payloadRef") == sk_id for e in events), f"SENDER_KEY leaked into u3:1 sync: {events}"
matches = [e for e in events if e.get("kind") == "GROUP_MESSAGE" and e.get("conversationId") == grp1 and e.get("payloadRef") == data_id]
assert len(matches) == 1, f"u3:1 expected 1 GROUP_MESSAGE for {data_id}, got {matches}"
assert matches[0]["pts"] == exp_pts, f"u3:1 sentinel pts mismatch: expected {exp_pts}, got {matches[0]}"
assert matches[0]["pts"] > prev_max, f"u3:1 GROUP_MESSAGE pts <= prev_max: {matches[0]} vs {prev_max}"
print(matches[0]["pts"])
' "$GRP1_ID" "$GRP3_SK_MSG_ID" "$GRP3_DATA_MSG_ID" "$U1_GRP3_PTS" "$PREV_U3D1_GRP1_MAX_PTS_21")"

http_req GET "/api/v2/sync" "$U3_DEV2_TOKEN"
assert_status 200 "21d. u3 device 2 GET /api/v2/sync (no since)"
U3D2_SYNC_21_BODY="$LAST_BODY"
U3D2_GRP3_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, sk_id, data_id, exp_pts, old_pts = sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5]), int(sys.argv[6])
events = d.get("events", [])
assert d.get("hasMore") is False, f"u3:2 sync (no since) expected hasMore=false, got {d}"
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"u3:2 sync pts not strictly ascending: {pts_list}"
assert not any(e.get("payloadRef") == sk_id for e in events), f"SENDER_KEY leaked into u3:2 sync: {events}"
assert not any(e.get("pts") == old_pts for e in events), f"u3:2 leaked pre-join GROUP_MESSAGE pts={old_pts}: {events}"
matches = [e for e in events if e.get("kind") == "GROUP_MESSAGE" and e.get("conversationId") == grp1 and e.get("payloadRef") == data_id]
assert len(matches) == 1, f"u3:2 expected exactly 1 shared GROUP_MESSAGE sentinel for {data_id}, got {matches}"
assert matches[0]["pts"] == exp_pts, f"u3:2 sentinel pts mismatch: expected {exp_pts}, got {matches[0]}"
all_refs = [e for e in events if e.get("payloadRef") == data_id]
assert len(all_refs) == 1, f"expected 1 event total for payloadRef={data_id}, got {all_refs}"
print(matches[0]["pts"])
' "$GRP1_ID" "$GRP3_SK_MSG_ID" "$GRP3_DATA_MSG_ID" "$U1_GRP3_PTS" "$U1_GRP1_SENTINEL_PTS")"
echo "INFO: u1_grp1_21=${U1_GRP1_21_BODY}"
echo "INFO: u3_dev1_grp1_21=${U3D1_GRP1_21_BODY}"
echo "INFO: u3_dev2_sync_21_no_since=${U3D2_SYNC_21_BODY}"
pass "21d. 同账号多设备共享同一群哨兵验证通过：u3:2 无 since sync 看到唯一 GROUP_MESSAGE 哨兵 (pts=${U3D2_GRP3_PTS}, 与 u1/u3:1 同 pts=${U1_GRP3_PTS}, payloadRef=${GRP3_DATA_MSG_ID}，未见入群前 pts=${U1_GRP1_SENTINEL_PTS}，SENDER_KEY 未写同步事件)"

echo "[sync-e2e] DONE: passed=${PASSED} failed=${FAILED}"
