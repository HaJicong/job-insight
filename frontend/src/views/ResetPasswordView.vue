<script setup lang="ts">
import { computed, reactive, ref } from 'vue';
import { RouterLink, useRoute, useRouter } from 'vue-router';
import { ArrowLeft, KeyRound, LockKeyhole } from 'lucide-vue-next';
import { useMessage } from 'naive-ui';
import { resetPassword } from '@/api/auth';
import ThemeToggle from '@/components/common/ThemeToggle.vue';
import { getErrorMessage } from '@/utils/errors';

const route = useRoute();
const router = useRouter();
const message = useMessage();
const loading = ref(false);

const form = reactive({
  resetToken: String(route.query.token || ''),
  newPassword: '',
  confirmPassword: '',
});

const submitDisabled = computed(() => !form.resetToken || !form.newPassword || form.newPassword.length < 8 || form.newPassword !== form.confirmPassword);

async function submitResetPassword() {
  if (form.newPassword.length < 8) {
    message.warning('新密码至少需要 8 位');
    return;
  }
  if (form.newPassword !== form.confirmPassword) {
    message.warning('两次输入的新密码不一致');
    return;
  }

  loading.value = true;
  try {
    await resetPassword({
      resetToken: form.resetToken,
      newPassword: form.newPassword,
    });
    message.success('密码已重置，请重新登录');
    await router.replace('/login');
  } catch (error) {
    message.error(getErrorMessage(error, '密码重置失败'));
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <main class="account-page grid min-h-screen place-items-center px-5 py-8 text-white">
    <div class="absolute right-8 top-8 z-20">
      <ThemeToggle />
    </div>

    <section class="account-card w-full max-w-[460px] rounded-lg p-7">
      <div class="mb-7 flex items-center justify-between gap-4">
        <div>
          <p class="text-sm text-[#b4befe]">Password Reset</p>
          <h1 class="mt-2 text-2xl font-semibold text-[#f4f7ff]">设置新密码</h1>
        </div>
        <div class="grid h-12 w-12 place-items-center rounded-lg bg-[#89b4fa]/12 text-[#89b4fa] ring-1 ring-[#89b4fa]/25">
          <KeyRound :size="24" />
        </div>
      </div>

      <n-form @submit.prevent="submitResetPassword">
        <n-form-item label="重置令牌">
          <n-input v-model:value="form.resetToken" size="large" placeholder="请输入重置令牌" type="textarea" :autosize="{ minRows: 3, maxRows: 5 }" />
        </n-form-item>
        <n-form-item label="新密码">
          <n-input v-model:value="form.newPassword" size="large" type="password" show-password-on="click" placeholder="至少 8 位">
            <template #prefix>
              <LockKeyhole :size="17" />
            </template>
          </n-input>
        </n-form-item>
        <n-form-item label="确认新密码">
          <n-input v-model:value="form.confirmPassword" size="large" type="password" show-password-on="click" placeholder="请再次输入新密码" @keyup.enter="submitResetPassword">
            <template #prefix>
              <LockKeyhole :size="17" />
            </template>
          </n-input>
        </n-form-item>
        <n-button class="mt-1 w-full" type="primary" size="large" :loading="loading" :disabled="submitDisabled" @click="submitResetPassword">
          <template #icon>
            <KeyRound :size="17" />
          </template>
          保存新密码
        </n-button>
      </n-form>

      <RouterLink class="mt-5 inline-flex items-center gap-2 text-sm text-[#94e2d5] hover:text-[#b8fff3]" to="/login">
        <ArrowLeft :size="15" />
        返回登录
      </RouterLink>
    </section>
  </main>
</template>

<style scoped>
.account-page {
  background:
    radial-gradient(circle at 14% 18%, rgba(137, 180, 250, 0.18), transparent 28%),
    radial-gradient(circle at 82% 14%, rgba(148, 226, 213, 0.12), transparent 30%),
    linear-gradient(180deg, #11111b 0%, #181825 100%);
}

.account-card {
  border: 1px solid rgba(180, 190, 254, 0.28);
  background:
    linear-gradient(145deg, rgba(255, 255, 255, 0.11), transparent 34%),
    linear-gradient(180deg, rgba(26, 27, 47, 0.92), rgba(17, 18, 32, 0.96));
  box-shadow:
    0 34px 110px rgba(0, 0, 0, 0.44),
    inset 0 1px 0 rgba(255, 255, 255, 0.14);
}

.account-card :deep(.n-form-item-label) {
  color: rgba(205, 214, 244, 0.8);
}
</style>
