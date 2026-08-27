<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { Camera, KeyRound, Mail, Save, ShieldCheck, UserRound } from 'lucide-vue-next';
import { useMessage } from 'naive-ui';
import { changePassword, updateProfile, uploadAvatar } from '@/api/auth';
import PageHeader from '@/components/common/PageHeader.vue';
import { useAuthStore } from '@/stores/auth';
import { getErrorMessage } from '@/utils/errors';
import { resolveMediaUrl } from '@/utils/media';

const router = useRouter();
const message = useMessage();
const authStore = useAuthStore();
const passwordSaving = ref(false);
const profileSaving = ref(false);
const avatarUploading = ref(false);
const avatarInput = ref<HTMLInputElement | null>(null);

const profileForm = reactive({
  username: '',
  displayName: '',
  email: '',
});

const form = reactive({
  currentPassword: '',
  newPassword: '',
  confirmPassword: '',
});

const roleLabels = computed(() => {
  const map: Record<string, string> = {
    admin: '管理员',
    analyst: '分析师',
    viewer: '查看者',
  };
  return (authStore.user?.roles || []).map((role) => map[role] || role);
});

const userInitial = computed(() => authStore.user?.displayName?.slice(0, 1) || authStore.user?.username?.slice(0, 1) || '智');
const passwordDisabled = computed(() => !form.currentPassword || !form.newPassword || form.newPassword !== form.confirmPassword || form.newPassword.length < 8);
const profileDisabled = computed(() => !profileForm.username.trim() || !profileForm.displayName.trim() || profileSaving.value);
const avatarSrc = computed(() => resolveMediaUrl(authStore.user?.avatarUrl));

watch(
  () => authStore.user,
  (user) => {
    profileForm.username = user?.username || '';
    profileForm.displayName = user?.displayName || user?.username || '';
    profileForm.email = user?.email || '';
  },
  { immediate: true },
);

async function submitProfile() {
  if (!profileForm.username.trim()) {
    message.warning('账号不能为空');
    return;
  }
  if (!profileForm.displayName.trim()) {
    message.warning('显示名称不能为空');
    return;
  }
  profileSaving.value = true;
  try {
    const updated = await updateProfile({
      username: profileForm.username.trim(),
      displayName: profileForm.displayName.trim(),
      email: profileForm.email.trim() || undefined,
    });
    authStore.setSession(updated);
    message.success('个人资料已更新');
  } catch (error) {
    message.error(getErrorMessage(error, '个人资料更新失败'));
  } finally {
    profileSaving.value = false;
  }
}

function chooseAvatar() {
  avatarInput.value?.click();
}

async function handleAvatarSelected(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  if (!file) return;
  if (!file.type.startsWith('image/')) {
    message.warning('请选择图片文件');
    input.value = '';
    return;
  }
  if (file.size > 2 * 1024 * 1024) {
    message.warning('头像文件不能超过 2MB');
    input.value = '';
    return;
  }

  avatarUploading.value = true;
  try {
    const updated = await uploadAvatar(file);
    authStore.setUser(updated);
    message.success('头像已更新');
  } catch (error) {
    message.error(getErrorMessage(error, '头像上传失败'));
  } finally {
    avatarUploading.value = false;
    input.value = '';
  }
}

async function submitPassword() {
  if (form.newPassword.length < 8) {
    message.warning('新密码至少需要 8 位');
    return;
  }
  if (form.newPassword !== form.confirmPassword) {
    message.warning('两次输入的新密码不一致');
    return;
  }

  passwordSaving.value = true;
  try {
    await changePassword({
      currentPassword: form.currentPassword,
      newPassword: form.newPassword,
    });
    message.success('密码已更新，请重新登录');
    await authStore.logout();
    await router.replace('/login');
  } catch (error) {
    message.error(getErrorMessage(error, '密码更新失败'));
  } finally {
    passwordSaving.value = false;
  }
}
</script>

<template>
  <div>
    <PageHeader title="个人资料" subtitle="查看当前账号身份并维护登录密码。" />

    <div class="grid gap-5 xl:grid-cols-[minmax(0,0.86fr)_minmax(420px,1fr)]">
      <section class="glass-panel rounded-lg p-5">
        <div class="flex items-start gap-4">
          <div class="profile-avatar">
            <img v-if="avatarSrc" :src="avatarSrc" alt="" />
            <span v-else>{{ userInitial }}</span>
          </div>
          <div class="min-w-0">
            <p class="truncate text-xl font-semibold text-primary">{{ authStore.user?.displayName || authStore.user?.username }}</p>
            <p class="mt-1 truncate text-sm text-muted">{{ authStore.user?.username }}</p>
            <div class="mt-4 flex flex-wrap gap-2">
              <span v-for="role in roleLabels" :key="role" class="rounded-full bg-emerald-100/10 px-3 py-1 text-xs font-medium text-emerald-100">
                {{ role }}
              </span>
            </div>
            <div class="mt-4">
              <input ref="avatarInput" class="hidden" type="file" accept="image/png,image/jpeg,image/gif,image/webp" @change="handleAvatarSelected" />
              <n-button secondary size="small" :loading="avatarUploading" @click="chooseAvatar">
                <template #icon>
                  <Camera :size="15" />
                </template>
                上传头像
              </n-button>
            </div>
          </div>
        </div>

        <div class="mt-6 grid gap-3">
          <div class="profile-info-row">
            <div class="profile-info-icon">
              <UserRound :size="17" />
            </div>
            <div>
              <p class="text-xs text-muted">账号</p>
              <p class="text-sm font-medium text-primary">{{ authStore.user?.username }}</p>
            </div>
          </div>
          <div class="profile-info-row">
            <div class="profile-info-icon">
              <Mail :size="17" />
            </div>
            <div>
              <p class="text-xs text-muted">邮箱</p>
              <p class="text-sm font-medium text-primary">{{ authStore.user?.email || '-' }}</p>
            </div>
          </div>
          <div class="profile-info-row">
            <div class="profile-info-icon">
              <ShieldCheck :size="17" />
            </div>
            <div>
              <p class="text-xs text-muted">状态</p>
              <p class="text-sm font-medium text-primary">{{ authStore.user?.status === 'disabled' ? '已禁用' : '启用中' }}</p>
            </div>
          </div>
        </div>
      </section>

      <div class="grid gap-5">
        <section class="glass-panel rounded-lg p-5">
          <div class="mb-5 flex items-center gap-3">
            <div class="grid h-10 w-10 place-items-center rounded-lg bg-emerald-100/12 text-emerald-100">
              <UserRound :size="20" />
            </div>
            <div>
              <h2 class="text-base font-semibold text-primary">编辑资料</h2>
              <p class="text-xs text-muted">更新账号、显示名称和联系邮箱</p>
            </div>
          </div>

          <n-form label-placement="top" @submit.prevent="submitProfile">
            <n-form-item label="账号">
              <n-input v-model:value="profileForm.username" placeholder="请输入登录账号" />
            </n-form-item>
            <n-form-item label="显示名称">
              <n-input v-model:value="profileForm.displayName" placeholder="请输入显示名称" />
            </n-form-item>
            <n-form-item label="邮箱">
              <n-input v-model:value="profileForm.email" placeholder="请输入邮箱" />
            </n-form-item>
            <div class="flex justify-end">
              <n-button type="primary" :loading="profileSaving" :disabled="profileDisabled" @click="submitProfile">
                <template #icon>
                  <Save :size="16" />
                </template>
                保存资料
              </n-button>
            </div>
          </n-form>
        </section>

        <section class="glass-panel rounded-lg p-5">
          <div class="mb-5 flex items-center gap-3">
            <div class="grid h-10 w-10 place-items-center rounded-lg bg-amber-100/12 text-amber-100">
              <KeyRound :size="20" />
            </div>
            <div>
              <h2 class="text-base font-semibold text-primary">修改密码</h2>
              <p class="text-xs text-muted">更新后需要重新登录</p>
            </div>
          </div>

          <n-form label-placement="top" @submit.prevent="submitPassword">
            <n-form-item label="当前密码">
              <n-input v-model:value="form.currentPassword" type="password" show-password-on="click" placeholder="请输入当前密码" />
            </n-form-item>
            <n-form-item label="新密码">
              <n-input v-model:value="form.newPassword" type="password" show-password-on="click" placeholder="至少 8 位" />
            </n-form-item>
            <n-form-item label="确认新密码">
              <n-input v-model:value="form.confirmPassword" type="password" show-password-on="click" placeholder="请再次输入新密码" @keyup.enter="submitPassword" />
            </n-form-item>
            <div class="flex justify-end">
              <n-button type="primary" :loading="passwordSaving" :disabled="passwordDisabled" @click="submitPassword">
                <template #icon>
                  <KeyRound :size="16" />
                </template>
                保存新密码
              </n-button>
            </div>
          </n-form>
        </section>
      </div>
    </div>
  </div>
</template>

<style scoped>
.profile-avatar {
  display: grid;
  width: 76px;
  height: 76px;
  flex-shrink: 0;
  place-items: center;
  overflow: hidden;
  color: rgb(209 250 229);
  font-size: 1.75rem;
  font-weight: 700;
  border: 1px solid rgba(110, 231, 183, 0.22);
  border-radius: 8px;
  background: rgba(110, 231, 183, 0.12);
}

.profile-avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.profile-info-row {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 56px;
  padding: 12px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.04);
}

.profile-info-icon {
  display: grid;
  width: 34px;
  height: 34px;
  place-items: center;
  color: var(--brand);
  border-radius: 8px;
  background: rgba(137, 180, 250, 0.12);
}
</style>
