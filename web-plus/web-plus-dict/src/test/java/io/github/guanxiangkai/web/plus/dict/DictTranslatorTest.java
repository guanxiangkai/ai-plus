package io.github.guanxiangkai.web.plus.dict;

import io.github.guanxiangkai.web.plus.core.annotation.DictField;
import io.github.guanxiangkai.web.plus.core.spi.ResponseTranslator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DictTranslatorTest {

    @Test
    void translate_reusesCachedMetadataAcrossSameType() throws Exception {
        RedisDictStore dictStore = mock(RedisDictStore.class);
        when(dictStore.translate("sys_status", "1")).thenReturn("启用");
        when(dictStore.translate("sys_gender", "M")).thenReturn("男");
        when(dictStore.translate("sys_status", "0")).thenReturn("禁用");
        when(dictStore.translate("sys_gender", "F")).thenReturn("女");

        DictTranslator translator = new DictTranslator(dictStore);
        assertThat(translator).isInstanceOf(ResponseTranslator.class);

        UserView first = new UserView();
        first.setStatus("1");
        first.setGender("M");
        translator.translate(first);

        Field field = DictTranslator.class.getDeclaredField("BINDINGS");
        field.setAccessible(true);
        var bindings = (ClassValue<?>) field.get(null);
        Object firstPlan = bindings.get(UserView.class);

        UserView second = new UserView();
        second.setStatus("0");
        second.setGender("F");
        translator.translate(second);

        assertThat(first.getStatusLabel()).isEqualTo("启用");
        assertThat(first.getGenderText()).isEqualTo("男");
        assertThat(second.getStatusLabel()).isEqualTo("禁用");
        assertThat(second.getGenderText()).isEqualTo("女");

        org.junit.jupiter.api.Assertions.assertSame(firstPlan, bindings.get(UserView.class));
        org.junit.jupiter.api.Assertions.assertNotSame(firstPlan, bindings.get(BaseView.class));
    }

    @Test
    void sharedBindingsNeverReuseLabelsAcrossStores() {
        var firstStore = mock(RedisDictStore.class);
        var secondStore = mock(RedisDictStore.class);
        when(firstStore.translate("sys_status", "1")).thenReturn("A");
        when(secondStore.translate("sys_status", "1")).thenReturn("B");
        var view = new UserView();
        view.setStatus("1");
        assertThat(new DictTranslator(firstStore).translate(view).getStatusLabel()).isEqualTo("A");
        assertThat(new DictTranslator(secondStore).translate(view).getStatusLabel()).isEqualTo("B");
    }

    static class BaseView {
        @DictField(type = "sys_status")
        private String status;
        private String statusLabel;

        void setStatus(String status) {
            this.status = status;
        }

        String getStatusLabel() {
            return statusLabel;
        }
    }

    static class UserView extends BaseView {
        @DictField(type = "sys_gender", labelField = "genderText")
        private String gender;
        private String genderText;

        void setGender(String gender) {
            this.gender = gender;
        }

        String getGenderText() {
            return genderText;
        }
    }
}
