package com.yangyun.app.controller;

import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import oshi.SystemInfo;
import oshi.hardware.CentralProcessor;
import oshi.hardware.HardwareAbstractionLayer;
import oshi.software.os.OperatingSystem;
import oshi.software.os.OSProcess;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统信息四件套（对应 Go systemInfo.go 的 gopsutil，Java 用 OSHI 等价实现）。
 *
 * <p>迁移到后台管理：路径从原 {@code /api/system-*} 改为 {@code /api/admin/system/*}，
 * 需 ADMIN 角色（见 {@code SecurityConfig} 中 {@code /api/admin/**} 的配置）。
 * 原公开接口不再保留，避免未授权用户读取主机信息（hostname / 内核版本 / 序列号 / 全量进程列表）。</p>
 *
 * <p>所有响应统一为 {@link Result}，业务数据放在 {@code data} 下；
 * 例如 {@code /api/admin/system/cpu} 响应形如
 * {@code {"code":200,"message":"ok","data":{"cpus":[...], "timestamp":...}}}。</p>
 */
@RestController
@RequestMapping("/api/admin/system")
@RequiredArgsConstructor
@Tag(name = "系统监控", description = "CPU / 内存 / 主机 / 进程信息（需 ADMIN）")
public class SystemInfoController {

    private final SystemInfo systemInfo = new SystemInfo();

    @GetMapping("/cpu")
    @Operation(summary = "CPU 信息列表")
    public Result<Map<String, Object>> cpu() {
        HardwareAbstractionLayer hal = systemInfo.getHardware();
        CentralProcessor processor = hal.getProcessor();
        List<Map<String, Object>> cpus = new ArrayList<>();
        long now = System.currentTimeMillis();
        int i = 0;
        for (CentralProcessor.LogicalProcessor lp : processor.getLogicalProcessors()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cpu", i++);
            m.put("core", lp.getPhysicalProcessorNumber());
            m.put("processor", lp.getProcessorNumber());
            m.put("vendor", processor.getProcessorIdentifier().getVendor());
            m.put("family", processor.getProcessorIdentifier().getFamily());
            m.put("model", processor.getProcessorIdentifier().getModel());
            m.put("modelName", processor.getProcessorIdentifier().getName());
            m.put("mhz", processor.getProcessorIdentifier().getVendorFreq() / 1_000_000);
            m.put("cacheSize", 0);
            m.put("flags", "");
            m.put("microcode", "");
            cpus.add(m);
        }
        return Resp.ok(Map.of("cpus", cpus, "timestamp", now));
    }

    @GetMapping("/mem")
    @Operation(summary = "内存信息")
    public Result<Map<String, Object>> mem() {
        var mem = systemInfo.getHardware().getMemory();
        long total = mem.getTotal();
        long available = mem.getAvailable();
        long used = total - available;
        double usedPercent = total > 0 ? (double) used / total * 100 : 0;
        Map<String, Object> memInfo = new LinkedHashMap<>();
        memInfo.put("total", total);
        memInfo.put("available", available);
        memInfo.put("used", used);
        memInfo.put("usedPercent", Math.round(usedPercent * 100) / 100.0);
        memInfo.put("free", available);
        memInfo.put("virtualTotal", mem.getVirtualMemory().getSwapTotal());
        memInfo.put("virtualUsed", mem.getVirtualMemory().getSwapUsed());
        return Resp.ok(Map.of("memInfo", memInfo));
    }

    @GetMapping("/host")
    @Operation(summary = "主机信息")
    public Result<Map<String, Object>> host() {
        OperatingSystem os = systemInfo.getOperatingSystem();
        var computerSystem = systemInfo.getHardware().getComputerSystem();
        Map<String, Object> hostInfo = new LinkedHashMap<>();
        hostInfo.put("hostname", os.getNetworkParams().getHostName());
        hostInfo.put("os", os.getFamily());
        hostInfo.put("platform", os.getManufacturer());
        hostInfo.put("kernelArch", os.getBitness() == 64 ? "x86_64" : "x86");
        hostInfo.put("kernelVersion", os.getVersionInfo().getVersion());
        hostInfo.put("osVersion", os.getVersionInfo().getBuildNumber());
        hostInfo.put("uptime", os.getSystemUptime());
        hostInfo.put("bootTime", os.getSystemBootTime());
        hostInfo.put("hostId", computerSystem.getSerialNumber());
        hostInfo.put("model", computerSystem.getModel());
        return Resp.ok(Map.of("hostInfo", hostInfo));
    }

    @GetMapping("/process")
    @Operation(summary = "全量进程列表")
    public Result<Map<String, Object>> process() {
        OperatingSystem os = systemInfo.getOperatingSystem();
        List<OSProcess> processes = os.getProcesses();
        List<Map<String, Object>> procInfo = new ArrayList<>();
        for (OSProcess p : processes) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("Pid", p.getProcessID());
            m.put("Name", p.getName());
            m.put("Cmdline", p.getCommandLine());
            m.put("Cwd", p.getCurrentWorkingDirectory());
            m.put("Exe", p.getPath());
            m.put("ProcHash", ""); // 与原版一致：恒空
            m.put("CpuPercent", (p.getKernelTime() + p.getUserTime()) / 1000.0);
            m.put("MemPercent", Math.round(p.getResidentMemory() / 1024.0));
            procInfo.add(m);
        }
        return Resp.ok(Map.of("procInfo", procInfo));
    }
}