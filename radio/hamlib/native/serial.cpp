#include "adapter.hpp"
#include <hamlib/rig.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <memory>
#include <stdexcept>

namespace {
struct ReadModel {
    int id;
    int yaesu_id = 0;
    int civ = 0;
};

constexpr ReadModel models[] = {
    {RIG_MODEL_FT710, 800}, {RIG_MODEL_FT991, 570}, {RIG_MODEL_FT891, 135},
    {RIG_MODEL_FTDX10, 761}, {RIG_MODEL_FTDX101D, 681}, {RIG_MODEL_FTDX101MP, 682},
    {RIG_MODEL_FTDX1200, 583}, {RIG_MODEL_FTDX3000, 460},
    {RIG_MODEL_TS2000}, {RIG_MODEL_TS480}, {RIG_MODEL_TS590S}, {RIG_MODEL_TS590SG},
    {RIG_MODEL_IC7300, 0, 0x94}, {RIG_MODEL_IC7100, 0, 0x88}, {RIG_MODEL_IC7610, 0, 0x98},
    {RIG_MODEL_IC705, 0, 0xa4}, {RIG_MODEL_IC9700, 0, 0xa2}
};

bool digits(const std::string& value, size_t start, size_t count) {
    return value.size() >= start + count &&
        value.find_first_not_of("0123456789", start) >= start + count;
}

bool identity(const ReadModel& model, const std::string& response) {
    if (response.size() != 7 || response.compare(0, 2, "ID") || !digits(response, 2, 4) ||
        response.back() != ';') return false;
    int id = std::stoi(response.substr(2, 4));
    return id == model.yaesu_id || (model.id == RIG_MODEL_FT991 && id == 670) ||
        (model.id == RIG_MODEL_FTDX3000 && id == 462);
}

bool permitted(const ReadModel& model, const std::string& cmd) {
    if (model.civ) {
        if (cmd.size() < 6 || cmd.compare(0, 2, "\xfe\xfe") ||
            static_cast<unsigned char>(cmd[2]) != model.civ || cmd[3] != '\xe0' || cmd.back() != '\xfd')
            return false;
        const auto op = cmd.substr(4, cmd.size() - 5);
        return op == "\x03" || op == std::string("\x25\x00", 2) || op == std::string("\x26\x00", 2) ||
            op == "\x1a\x03" || op == std::string("\x1c\x00", 2);
    }
    if (cmd == "FA;") return true;
    if (model.yaesu_id)
        return cmd == "MD0;" || cmd == "SH0;" || cmd == "NA0;" || cmd == "TX;";
    return cmd == "MD;" || cmd == "IF;" || cmd == "SL;" || cmd == "SH;" ||
        cmd == "SF0;" || cmd == "FW;";
}

bool valid(const ReadModel& model, const std::string& cmd, const std::string& reply) {
    if (model.civ) {
        if (reply.size() <= cmd.size() || reply.compare(0, 3, "\xfe\xfe\xe0") || reply[3] != cmd[2] ||
            reply.compare(4, cmd.size() - 5, cmd, 4, cmd.size() - 5) || reply.back() != '\xfd') return false;
        auto data = reply.substr(cmd.size() - 1, reply.size() - cmd.size());
        auto bcd = [](unsigned char b) { return b % 16 < 10 && b / 16 < 10; };
        switch (cmd[4]) {
            case 0x03:
            case 0x25: return data.size() == 5 && std::all_of(data.begin(), data.end(), bcd);
            case 0x26: return data.size() == 3 && bcd(data[0]) && uint8_t(data[1]) <= 3 &&
                data[2] >= 1 && data[2] <= 3;
            case 0x1a: return data.size() == 1 && bcd(data[0]);
            case 0x1c: return data.size() == 1 && (data[0] == 0 || data[0] == 1);
            default: return false;
        }
    }
    if (reply.size() < cmd.size() + 1 || reply.compare(0, cmd.size() - 1, cmd, 0, cmd.size() - 1) ||
        reply.find(';') != reply.size() - 1 ||
        reply.find_first_not_of("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 +-;") != std::string::npos) return false;
    auto values = reply.size() - cmd.size();
    if (cmd == "FA;") return (model.yaesu_id ? (values == 8 || values == 9) : values == 11) &&
        digits(reply, 2, values);
    if (cmd == "IF;") return reply.size() == 38 && digits(reply, 2, 11) &&
        (reply[28] == '0' || reply[28] == '1');
    if (cmd == "TX;") return values == 1 && reply[2] >= '0' && reply[2] <= '3';
    if (cmd == "SF0;") return reply.size() == 16 && digits(reply, 3, 11) && digits(reply, 14, 1);
    if (cmd == "MD;" || cmd == "MD0;") return values == 1 &&
        std::string("0123456789ABCDE").find(reply[cmd.size()-1]) != std::string::npos;
    return values <= 4 && digits(reply, cmd.size() - 1, values);
}

struct Session {
    cbcat::Exchange& wire;
    const ReadModel& model;
    std::string reply;
    int budget = 12;
    bool failed = false;
};
thread_local Session* active = nullptr;
struct Scope {
    explicit Scope(Session& s) { active = &s; }
    ~Scope() { active = nullptr; }
};
}

// Intercept only the synchronous Hamlib backend called under the adapter gate.
// Other calls, including the built-in Dummy checks, retain upstream behavior.
extern "C" {
int __real_write_block(hamlib_port_t*, const unsigned char*, size_t);
int __real_rig_flush(hamlib_port_t*);
int __real_read_string(hamlib_port_t*, unsigned char*, size_t, const char*, int, int, int);
int __real_read_string_direct(hamlib_port_t*, unsigned char*, size_t, const char*, int, int, int);
int __wrap_rig_flush(hamlib_port_t* p) {
    return active ? RIG_OK : __real_rig_flush(p);
}
int __wrap_write_block(hamlib_port_t* p, const unsigned char* data, size_t size) {
    if (!active) return __real_write_block(p, data, size);
    auto& s = *active;
    try {
        if (s.failed || --s.budget < 0 || size > 16) throw std::runtime_error("budget");
        std::string cmd(reinterpret_cast<const char*>(data), size);
        if (!s.reply.empty() || !permitted(s.model, cmd)) throw std::runtime_error("Unexpected command");
        s.reply = s.wire.query(cmd);
        if (s.reply.size() > 128 || !valid(s.model, cmd, s.reply)) throw std::runtime_error("response");
        return RIG_OK;
    } catch (...) {
        s.failed = true;
        return -RIG_EIO;
    }
}
int __wrap_read_string(hamlib_port_t* p, unsigned char* out, size_t max, const char* stop, int n, int flush, int len) {
    if (!active) return __real_read_string(p, out, max, stop, n, flush, len);
    auto& s = *active;
    if (s.failed || s.reply.empty() || s.reply.size() >= max) {
        s.failed = true;
        return -RIG_EIO;
    }
    int size = s.reply.size();
    memcpy(out, s.reply.c_str(), size + 1);
    s.reply.clear();
    return size;
}
int __wrap_read_string_direct(hamlib_port_t* p, unsigned char* out, size_t max, const char* stop, int n, int flush, int len) {
    if (!active) return __real_read_string_direct(p, out, max, stop, n, flush, len);
    return __wrap_read_string(p, out, max, stop, n, flush, len);
}
}

namespace cbcat {
bool supports_snapshot(int model) {
    return std::any_of(std::begin(models), std::end(models),
        [model](const ReadModel& entry) { return entry.id == model; });
}
Snapshot read_locked(int model, Exchange& wire) {
    auto selected = std::find_if(std::begin(models), std::end(models),
        [model](const ReadModel& entry) { return entry.id == model; });
    if (selected == std::end(models)) throw std::invalid_argument("Unsupported read model");
    // TX; queries status in NewCAT but can key other radios. Verify the exact Yaesu ID first.
    if (selected->yaesu_id && !identity(*selected, wire.query("ID;")))
        throw std::runtime_error("Radio identity mismatch");
    Session session{wire, *selected};
    Scope scope(session);
    auto caps = std::make_unique<rig_caps>();
    std::unique_ptr<RIG, decltype(&rig_cleanup)> rig(rig_init(model), rig_cleanup);
    if (!rig) throw std::runtime_error("model");
    // Use a private capabilities copy. Normal open/close hooks can set AI, power
    // or the VFO. The Android owner already opened the port. Never open an OS path.
    *caps = *rig->caps;
    if (caps->port_type != RIG_PORT_SERIAL || !caps->get_freq || !caps->get_mode || !caps->get_ptt)
        throw std::runtime_error("Missing read capability");
    rig->caps = caps.get();
    auto& state = *HAMLIB_STATE(rig.get());
    state.rigport.type.rig = RIG_PORT_NONE;
    state.rigport.pathname[0] = state.rigport_deprecated.pathname[0] = 0;
    state.pttport.type.ptt = state.pttport_deprecated.type.ptt = RIG_PTT_NONE;
    state.dcdport.type.dcd = state.dcdport_deprecated.type.dcd = RIG_DCD_NONE;
    state.async_data_enabled = 0;
    state.auto_disable_screensaver = 0;
    state.current_vfo = RIG_VFO_A;
    state.rigport.retry = 0;
    state.rigport.timeout = 400;
    const auto freq = caps->get_freq;
    caps->rig_open = nullptr;
    caps->rig_close = nullptr;
    caps->get_vfo = nullptr;
    caps->get_freq = nullptr;
    caps->send_morse = nullptr;
    if (rig_open(rig.get()) != RIG_OK) throw std::runtime_error("open");
    caps->get_freq = freq;
    freq_t hz = 0;
    rmode_t mode = RIG_MODE_NONE;
    pbwidth_t width = 0;
    ptt_t ptt = RIG_PTT_OFF;
    if (freq(rig.get(), RIG_VFO_A, &hz) != RIG_OK || session.failed || !std::isfinite(hz) || hz < 1 || hz > 9999999999.0)
        throw std::runtime_error("frequency");
    if (caps->get_mode(rig.get(), RIG_VFO_A, &mode, &width) != RIG_OK || session.failed || mode == RIG_MODE_NONE)
        throw std::runtime_error("mode");
    if (caps->get_ptt(rig.get(), RIG_VFO_A, &ptt) != RIG_OK || session.failed)
        throw std::runtime_error("status");
    const char* label = rig_strrmode(mode);
    if (!label || !*label || !session.reply.empty()) throw std::runtime_error("Incomplete response");
    return {static_cast<int64_t>(hz), label, ptt != RIG_PTT_OFF};
}
}
