#include "adapter.hpp"
#include <iostream>
#include <stdexcept>
#include <utility>

namespace {
using Frames = std::vector<std::pair<std::string,std::string>>;
struct Replay : cbcat::Exchange {
    Frames frames;
    size_t index = 0;
    explicit Replay(Frames input) : frames(std::move(input)) {}
    std::string query(const std::string& command) override {
        if (index >= frames.size() || command != frames[index].first)
            throw std::runtime_error("Unexpected query");
        return frames[index++].second;
    }
};

void expect(int model, Frames frames, long hz, bool tx) {
    Replay wire(std::move(frames));
    try {
        auto result = cbcat::read_radio(model, wire);
        if (wire.index != wire.frames.size() || result.hz != hz || result.mode != "USB" || result.transmitting != tx)
            throw std::runtime_error("Wrong snapshot");
    } catch (...) {
        std::cerr << "Model " << model << " after " << wire.index << " frames\n";
        throw;
    }
}
void reject(int model, Frames frames) {
    Replay wire(std::move(frames));
    try { cbcat::read_radio(model, wire); }
    catch (const std::exception&) {
        if (wire.index == wire.frames.size()) return;
    }
    throw std::runtime_error("Invalid transaction accepted or stopped at wrong frame");
}
Frames yaesu(std::string id, bool narrow = false) {
    Frames frames{{"ID;", "ID"+id+";"}, {"FA;", "FA027265000;"}, {"MD0;", "MD02;"}, {"SH0;", "SH0016;"}};
    if (narrow) frames.emplace_back("NA0;", "NA00;");
    frames.emplace_back("TX;", "TX0;");
    return frames;
}

Frames icom(unsigned char address) {
    using namespace std::string_literals;
    const auto request = "\xfe\xfe"s + char(address) + "\xe0"s;
    const auto reply = "\xfe\xfe\xe0"s + char(address);
    const auto freq = "\x00\x50\x04\x27\x00\xfd"s;
    return {
        {request+"\x03\xfd"s, reply+"\x03"s+freq},
        {request+"\x25\x00\xfd"s, reply+"\x25\x00"s+freq},
        {request+"\x26\x00\xfd"s, reply+"\x26\x00\x01\x00\x01\xfd"s},
        {request+"\x1a\x03\xfd"s, reply+"\x1a\x03\x30\xfd"s},
        {request+"\x1c\x00\xfd"s, reply+"\x1c\x00\x01\xfd"s}
    };
}
}

int main() {
    for (auto [id, code] : std::vector<std::pair<int,std::string>>{
         {1049,"0800"},{1042,"0761"},{1040,"0681"},{1044,"0682"},
         {1035,"0570"},{1036,"0135"},{1037,"0460"},{1034,"0583"}})
        expect(id, yaesu(code, id < 1040), 27265000, false);
    for (int id : {2014,2028,2031,2037}) {
        Frames frames{{"FA;","FA00027265000;"}};
        if (id < 2031) frames.emplace_back("MD;","MD2;");
        else {
            frames.emplace_back("SF0;","SF0000272650002;");
            frames.emplace_back("SH;","SH05;");
            frames.emplace_back("SL;","SL05;");
        }
        if (id == 2028) frames.emplace_back("FW;","FW2400;");
        frames.emplace_back("IF;","IF00027265000     +000000000120000000;");
        expect(id, frames, 27265000, true);
    }
    for (auto [id,address] : std::vector<std::pair<int,int>>{
         {3073,0x94},{3070,0x88},{3078,0x98},{3085,0xa4},{3081,0xa2}})
        expect(id, icom(address), 27045000, true);
    reject(1, {});
    reject(999999, {});
    reject(1049, {{"ID;", "ID0570;"}});
    reject(1049, {{"ID;", "ID0800;"},{"FA;","FA02726X000;"}});
    reject(2014, {{"FA;","FA00027265000"}});
    reject(2014, {{"FA;",""}});
    auto bad = icom(0x94);
    bad.resize(2);
    bad.back().second[6] = char(0xab);
    reject(3073, bad);
    expect(1049, yaesu("0800"), 27265000, false);
    cbcat::check_dummy();
    std::cout << "PASS 17 serial models, invalid data, reopen and Dummy isolation\n";
}
