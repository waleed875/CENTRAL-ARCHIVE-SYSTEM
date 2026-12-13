package com.centralArchiveSystem.Archive.project.file;

import com.centralArchiveSystem.Archive.common.dto.ApiResponse;
import com.centralArchiveSystem.Archive.common.dto.ErrorResponse;
import com.centralArchiveSystem.Archive.import_.package_.PackageFilePreviewController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;

/** Preserve intentional preview statuses before the application's generic 500 handler.
 * Scope the change to preview controllers; never expose arbitrary exception text. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {FilePreviewController.class, PackageFilePreviewController.class})
public class PreviewExceptionAdvice {
    private static final Logger log = LoggerFactory.getLogger(PreviewExceptionAdvice.class);
    private static final Set<String> SAFE_REASONS = Set.of(
            "هذا الملف ليس PDF صالحًا للمعاينة",
            "هذا الملف ليس PDF",
            "يوجد عدد كبير من معاينات PDF قيد التنفيذ؛ حاول مجددًا",
            "عدد معاينات PDF كبير حاليًا؛ حاول مجددًا",
            "تعذر فتح PDF، قد يكون مشفرًا أو تالفًا",
            "تعذر عرض صفحة PDF، قد يكون الملف تالفًا أو محميًا بكلمة مرور",
            "تعذر تنظيف ملف معاينة PDF المؤقت",
            "رقم صفحة PDF غير صالح",
            "رقم صفحة PDF غير موجود",
            "ملف PDF أكبر من حد المعاينة المؤقتة (512 ميغابايت)",
            "تعذر قراءة PDF من مخزن الملفات",
            "مستند PDF لا يحتوي صفحات",
            "يحتوي PDF على أكثر من 500 صفحة؛ لا تتوفر معاينة لهذا المستند",
            "تعذر قراءة PDF داخل الحزمة؛ قد يكون مشفرًا أو تالفًا",
            "أبعاد صفحة PDF غير صالحة",
            "تعذر تحويل صفحة PDF إلى صورة",
            "حجم الملف أكبر من الحد الآمن لمعاينته داخل الحزمة",
            "ملف الحزمة أكبر من الحد الآمن للمعاينة",
            "محتوى الملف لا يطابق البصمة أو الحجم المسجل في الحزمة",
            "تعذر فتح الملف من الحزمة بعد التحقق من سلامته",
            "الحزمة المطلوبة غير موجودة",
            "المشروع غير موجود في الحزمة",
            "الملف غير موجود في الحزمة",
            "يجب التحقق من الحزمة أولًا قبل فتح ملفاتها",
            "لا يتوفر فهرس حزمة تم التحقق منه",
            "بيانات سلامة الملف في الحزمة غير مكتملة",
            "اسم ملف الحزمة مفقود"
    );

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiResponse<ErrorResponse>> handlePreviewStatus(ResponseStatusException ex) {
        int status = ex.getStatusCode().value();
        String reason = ex.getReason();
        String message = reason != null && SAFE_REASONS.contains(reason) ? reason : switch (status) {
            case 400 -> "طلب المعاينة غير صالح";
            case 401 -> "انتهت الجلسة؛ يرجى تسجيل الدخول مجددًا";
            case 403 -> "لا تملك صلاحية معاينة هذا الملف";
            case 404 -> "لم يُعثر على الملف أو لم يعد متاحًا";
            case 409 -> "حالة الملف لا تسمح بمعاينته";
            case 413 -> "حجم الملف أكبر من الحد الآمن للمعاينة";
            case 415 -> "هذا النوع غير مدعوم للمعاينة";
            case 416 -> "تعذر طلب نطاق بيانات الملف";
            case 422 -> "تعذرت قراءة محتوى المستند";
            case 429 -> "محرك المعاينة مشغول حاليًا؛ حاول مجددًا";
            case 502, 503, 504 -> "تعذر الوصول إلى خدمة المعاينة أو مخزن الملفات";
            default -> "حدث خطأ أثناء معاينة الملف";
        };
        if (status >= 500 || (status == 422 && ex.getCause() != null)) {
            log.warn("Preview failed with HTTP {}", status, ex);
        }
        var response = ResponseEntity.status(ex.getStatusCode())
                .headers(ex.getHeaders())
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore());
        if (status == 429 && ex.getHeaders().getFirst(HttpHeaders.RETRY_AFTER) == null) {
            response.header(HttpHeaders.RETRY_AFTER, "1");
        }
        String code = "PREVIEW_HTTP_" + status;
        return response.body(ApiResponse.error(message, new ErrorResponse(code, message, null)));
    }
}
