package club.xiaojiawei.hs.vision

import org.jocl.*
import org.jocl.CL.*
import org.opencv.core.CvType
import org.opencv.core.Mat
import java.io.Closeable

/**
 * OpenCL GPU 带掩码模板匹配
 * @author 肖嘉威
 * @date 2026/11/10 00:19
 */
class OpenClTemplateMatcher(templates: List<Pair<Mat, Mat>>) : Closeable {
    val deviceName: String
    var completedMatches: Long = 0
        private set

    private var context: cl_context? = null
    private var queue: cl_command_queue? = null
    private var program: cl_program? = null
    private var kernel: cl_kernel? = null
    private val buffers = mutableListOf<cl_mem>()
    private val prepared = mutableListOf<Template>()

    private data class Template(
        val width: Int,
        val height: Int,
        val count: Int,
        val energy: Float,
        val x: cl_mem,
        val y: cl_mem,
        val values: cl_mem,
    )

    init {
        var initialized = false
        try {
            val platformCount = IntArray(1)
            checkCl(clGetPlatformIDs(0, null, platformCount), "查询 OpenCL 平台")
            val platforms = arrayOfNulls<cl_platform_id>(platformCount[0])
            if (platforms.isEmpty()) error("没有 OpenCL 平台")
            checkCl(clGetPlatformIDs(platforms.size, platforms, null), "读取 OpenCL 平台")
            var selectedPlatform: cl_platform_id? = null
            var selectedDevice: cl_device_id? = null
            platformLoop@ for (platform in platforms) {
                val count = IntArray(1)
                val status = clGetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, 0, null, count)
                if (status == CL_DEVICE_NOT_FOUND) continue
                checkCl(status, "查询 OpenCL GPU")
                if (count[0] == 0) continue
                val devices = arrayOfNulls<cl_device_id>(count[0])
                checkCl(clGetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, devices.size, devices, null), "读取 OpenCL GPU")
                for (device in devices) {
                    val available = IntArray(1)
                    val compiler = IntArray(1)
                    checkCl(
                        clGetDeviceInfo(
                            device,
                            CL_DEVICE_AVAILABLE,
                            Sizeof.cl_int.toLong(),
                            Pointer.to(available),
                            null
                        ), "查询 GPU 状态"
                    )
                    checkCl(
                        clGetDeviceInfo(
                            device,
                            CL_DEVICE_COMPILER_AVAILABLE,
                            Sizeof.cl_int.toLong(),
                            Pointer.to(compiler),
                            null
                        ), "查询 GPU 编译器"
                    )
                    if (available[0] != 0 && compiler[0] != 0) {
                        selectedPlatform = platform
                        selectedDevice = device
                        break@platformLoop
                    }
                }
            }
            val device = selectedDevice ?: error("没有可用且支持内核编译的 OpenCL GPU")
            val nameSize = LongArray(1)
            checkCl(clGetDeviceInfo(device, CL_DEVICE_NAME, 0, null, nameSize), "查询 GPU 名称长度")
            val name = ByteArray(nameSize[0].toInt())
            checkCl(
                clGetDeviceInfo(device, CL_DEVICE_NAME, name.size.toLong(), Pointer.to(name), null),
                "读取 GPU 名称"
            )
            deviceName = name.toString(Charsets.UTF_8).trimEnd('\u0000')
            val properties =
                cl_context_properties().apply { addProperty(CL_CONTEXT_PLATFORM.toLong(), selectedPlatform) }
            val status = IntArray(1)
            context = clCreateContext(properties, 1, arrayOf(device), null, null, status)
            checkCl(status[0], "创建 OpenCL 上下文")
            @Suppress("DEPRECATION")
            val commandQueue = clCreateCommandQueue(context, device, 0, status)
            queue = commandQueue
            checkCl(status[0], "创建 OpenCL 队列")
            program = clCreateProgramWithSource(context, 1, arrayOf(SOURCE), null, status)
            checkCl(status[0], "创建 OpenCL 程序")
            val buildStatus = clBuildProgram(program, 1, arrayOf(device), null, null, null)
            if (buildStatus != CL_SUCCESS) {
                val size = LongArray(1)
                clGetProgramBuildInfo(program, device, CL_PROGRAM_BUILD_LOG, 0, null, size)
                val log = ByteArray(size[0].toInt())
                if (log.isNotEmpty()) clGetProgramBuildInfo(
                    program,
                    device,
                    CL_PROGRAM_BUILD_LOG,
                    log.size.toLong(),
                    Pointer.to(log),
                    null
                )
                error("编译 OpenCL 内核失败 ($buildStatus): ${log.toString(Charsets.UTF_8).trimEnd('\u0000')}")
            }
            kernel = clCreateKernel(program, "masked_ccorr", status)
            checkCl(status[0], "创建 OpenCL 内核")
            for ((template, mask) in templates) {
                require(
                    !template.empty() && template.type() == CvType.CV_8UC1 && mask.type() == CvType.CV_8UC1 &&
                            template.rows() == mask.rows() && template.cols() == mask.cols()
                ) {
                    "模板和掩码必须是同尺寸的 CV_8UC1"
                }
                val pixels = bytes(template)
                val maskPixels = bytes(mask)
                val indices = maskPixels.indices.filter { maskPixels[it].toInt() != 0 }
                // 空掩码使用一个零值样本；能量为零，所有输出均为 -1。
                val count = indices.size.coerceAtLeast(1)
                val x = IntArray(count)
                val y = IntArray(count)
                val values = FloatArray(count)
                var energy = 0.0
                indices.forEachIndexed { index, offset ->
                    x[index] = offset % template.cols()
                    y[index] = offset / template.cols()
                    val value = (pixels[offset].toInt() and 255).toFloat()
                    values[index] = value
                    energy += value.toDouble() * value
                }
                prepared += Template(
                    template.cols(), template.rows(), count, energy.toFloat(),
                    cachedBuffer(Sizeof.cl_int.toLong() * count, Pointer.to(x)),
                    cachedBuffer(Sizeof.cl_int.toLong() * count, Pointer.to(y)),
                    cachedBuffer(Sizeof.cl_float.toLong() * count, Pointer.to(values))
                )
            }
            initialized = true
        } finally {
            if (!initialized) close()
        }
    }

    /**
     * 一次上传边缘图，按模板顺序返回 CV_32FC1 分数；调用方负责释放返回的 Mat。
     */
    fun match(edges: Mat): List<Mat> {
        require(edges.type() == CvType.CV_8UC1) { "边缘图必须是 CV_8UC1" }
        require(prepared.all { edges.cols() >= it.width && edges.rows() >= it.height }) { "边缘图不能小于模板" }
        check(context != null) { "OpenCL 匹配器已关闭" }
        if (prepared.isEmpty()) return emptyList()
        val pixels = bytes(edges)
        val status = IntArray(1)
        val image = clCreateBuffer(
            context,
            CL_MEM_READ_ONLY or CL_MEM_COPY_HOST_PTR,
            pixels.size.toLong(),
            Pointer.to(pixels),
            status
        )
        val results = mutableListOf<Mat>()
        var completed = false
        try {
            checkCl(status[0], "上传边缘图")
            for (template in prepared) {
                val width = edges.cols() - template.width + 1
                val height = edges.rows() - template.height + 1
                val scores = FloatArray(width * height)
                val output =
                    clCreateBuffer(context, CL_MEM_WRITE_ONLY, scores.size.toLong() * Sizeof.cl_float, null, status)
                try {
                    checkCl(status[0], "分配匹配分数")
                    var arg = 0
                    for (buffer in arrayOf(image, template.x, template.y, template.values)) {
                        checkCl(
                            clSetKernelArg(kernel, arg++, Sizeof.cl_mem.toLong(), Pointer.to(buffer)),
                            "设置 OpenCL 缓冲参数"
                        )
                    }
                    for (value in intArrayOf(edges.cols(), width, template.count)) {
                        checkCl(
                            clSetKernelArg(kernel, arg++, Sizeof.cl_int.toLong(), Pointer.to(intArrayOf(value))),
                            "设置 OpenCL 尺寸参数"
                        )
                    }
                    checkCl(
                        clSetKernelArg(
                            kernel,
                            arg++,
                            Sizeof.cl_float.toLong(),
                            Pointer.to(floatArrayOf(template.energy))
                        ), "设置模板能量"
                    )
                    checkCl(clSetKernelArg(kernel, arg, Sizeof.cl_mem.toLong(), Pointer.to(output)), "设置输出缓冲")
                    checkCl(
                        clEnqueueNDRangeKernel(
                            queue,
                            kernel,
                            2,
                            null,
                            longArrayOf(width.toLong(), height.toLong()),
                            null,
                            0,
                            null,
                            null
                        ), "执行 GPU 匹配"
                    )
                    checkCl(
                        clEnqueueReadBuffer(
                            queue,
                            output,
                            CL_TRUE,
                            0,
                            scores.size.toLong() * Sizeof.cl_float,
                            Pointer.to(scores),
                            0,
                            null,
                            null
                        ), "读取 GPU 分数"
                    )
                    completedMatches++
                    val result = Mat(height, width, CvType.CV_32FC1)
                    results += result
                    result.put(0, 0, scores)
                } finally {
                    if (output != null) clReleaseMemObject(output)
                }
            }
            completed = true
            return results
        } finally {
            if (image != null) clReleaseMemObject(image)
            if (!completed) results.forEach(Mat::release)
        }
    }

    override fun close() {
        buffers.asReversed().forEach { clReleaseMemObject(it) }
        buffers.clear()
        kernel?.let { clReleaseKernel(it) }
        kernel = null
        program?.let { clReleaseProgram(it) }
        program = null
        queue?.let { clReleaseCommandQueue(it) }
        queue = null
        context?.let { clReleaseContext(it) }
        context = null
    }

    private fun cachedBuffer(size: Long, data: Pointer): cl_mem {
        val status = IntArray(1)
        val buffer = clCreateBuffer(context, CL_MEM_READ_ONLY or CL_MEM_COPY_HOST_PTR, size, data, status)
        checkCl(status[0], "缓存模板")
        buffers += buffer
        return buffer
    }

    private fun bytes(mat: Mat): ByteArray {
        val pixels = ByteArray(mat.rows() * mat.cols())
        val row = ByteArray(mat.cols())
        for (y in 0 until mat.rows()) {
            mat.get(y, 0, row)
            row.copyInto(pixels, y * mat.cols())
        }
        return pixels
    }

    private fun checkCl(status: Int, operation: String) {
        if (status != CL_SUCCESS) throw CLException("$operation 失败 (OpenCL $status)", status)
    }

    private companion object {
        const val SOURCE = """
            __kernel void masked_ccorr(
                __global const uchar *image,
                __global const int *dx,
                __global const int *dy,
                __global const float *values,
                int image_width, int result_width, int count, float template_energy,
                __global float *scores) {
                int x = get_global_id(0);
                int y = get_global_id(1);
                float product = 0.0f;
                float image_energy = 0.0f;
                for (int i = 0; i < count; ++i) {
                    float pixel = image[(y + dy[i]) * image_width + x + dx[i]];
                    product += pixel * values[i];
                    image_energy += pixel * pixel;
                }
                float denominator = sqrt(image_energy * template_energy);
                float score = denominator > 0.0f ? product / denominator : -1.0f;
                scores[y * result_width + x] = isfinite(score) ? score : -1.0f;
            }
        """
    }
}
