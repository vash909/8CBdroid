#pragma once
#include <cstdint>
#include <string>
#include <vector>
namespace cbcat {
struct Model {
    int id;
    std::string manufacturer, name, status;
    int port, baud_min, baud_max;
    bool read_frequency, read_mode, read_ptt;
};
struct Dummy { int64_t frequency; bool usb; bool ptt_off; };
std::string version();
std::vector<Model> catalog();
Dummy check_dummy();
}

namespace cbcat {
// Synchronous, thread-confined callback. A new session is created for each snapshot.
struct Exchange {
    virtual std::string query(const std::string& command) = 0;
    virtual ~Exchange() = default;
};
struct Snapshot { int64_t hz; std::string mode; bool transmitting; };
bool supports_snapshot(int model);
Snapshot read_radio(int model, Exchange& wire);
}
