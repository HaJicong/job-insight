<script setup lang="ts">
import { reactive, ref } from 'vue';
import { RouterLink, useRouter } from 'vue-router';
import { ArrowLeft, KeyRound, MailQuestion } from 'lucide-vue-next';
import { useMessage } from 'naive-ui';
import { forgotPassword } from '@/api/auth';
import ThemeToggle from '@/components/common/ThemeToggle.vue';
import { getErrorMessage } from '@/utils/errors';

const router = useRouter();
const message = useMessage();
const loading = ref(false);

const form = reactive({
  identifier: '',
});

async function submitForgotPassword() {
  const identifier = form.identifier.trim();
  if (!identifier) return;
  loading.value = true;
  try {
    const result = await forgotPassword({ identifier });
    if (!result.accepted) {
      message.warning('未找到该账号或邮箱，请检查后重试');
      return;
    }
    if (result.resetToken) {
      message.success('账号已验证，请设置新密码');
      await router.push({ name: 'reset-password', query: { token: result.resetToken } });
      return;
    }
    message.success('重置请求已接收，请检查邮箱中的重置链接');
  } catch (error) {
    message.error(getErrorMessage(error, '请求失败'));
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

    <section class="account-card w-full max-w-[440px] rounded-lg p-7">
      <div class="mb-7 flex items-center justify-between gap-4">
        <div>
          <p class="text-sm text-[#b4befe]">Account Recovery</p>
          <h1 class="mt-2 text-2xl font-semibold text-[#f4f7ff]">找回密码</h1>
        </div>
        <div class="grid h-12 w-12 place-items-center rounded-lg bg-[#89b4fa]/12 text-[#89b4fa] ring-1 ring-[#89b4fa]/25">
          <MailQuestion :size="24" />
        </div>
      </div>

      <n-form @submit.prevent="submitForgotPassword">
        <n-form-item label="账号或邮箱">
          <n-input v-model:value="form.identifier" size="large" placeholder="请输入账号标识" clearable @keyup.enter="submitForgotPassword">
            <template #prefix>
              <MailQuestion :size="17" />
            </template>
          </n-input>
        </n-form-item>
        <n-button class="mt-1 w-full" type="primary" size="large" :loading="loading" :disabled="!form.identifier" @click="submitForgotPassword">
          <template #icon>
            <KeyRound :size="17" />
          </template>
          继续重置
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
