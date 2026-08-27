<script setup lang="ts">
import { h, onMounted, reactive, ref } from 'vue';
import { NButton, NPopconfirm, useMessage } from 'naive-ui';
import type { DataTableColumns } from 'naive-ui';
import { Edit3, Plus, RefreshCw, ShieldCheck } from 'lucide-vue-next';
import { createUser, getUsers, updateUser, updateUserStatus } from '@/api/users';
import ErrorBanner from '@/components/common/ErrorBanner.vue';
import PageHeader from '@/components/common/PageHeader.vue';
import StatusPill from '@/components/common/StatusPill.vue';
import type { ManagedUser } from '@/types';
import { getErrorMessage } from '@/utils/errors';

const message = useMessage();
const loading = ref(false);
const saving = ref(false);
const errorMessage = ref('');
const drawerVisible = ref(false);
const users = ref<ManagedUser[]>([]);
const editingUser = ref<ManagedUser | null>(null);

const form = reactive({
  username: '',
  password: '',
  displayName: '',
  email: '',
  role: 'viewer',
  status: 'active' as 'active' | 'disabled',
});

const roleOptions = [
  { label: '管理员', value: 'admin' },
  { label: '分析师', value: 'analyst' },
  { label: '查看者', value: 'viewer' },
];

const columns: DataTableColumns<ManagedUser> = [
  { title: '用户', key: 'displayName', render: (row) => h('div', { class: 'min-w-0' }, [h('p', { class: 'font-medium text-primary' }, row.displayName), h('p', { class: 'text-xs text-muted' }, row.username)]) },
  { title: '邮箱', key: 'email', ellipsis: { tooltip: true } },
  { title: '角色', key: 'roleLabels', render: (row) => h('div', { class: 'flex flex-wrap gap-2' }, row.roleLabels.map((role) => h('span', { class: 'rounded-full bg-emerald-100/10 px-2.5 py-1 text-xs text-emerald-100' }, role))) },
  { title: '状态', key: 'status', render: (row) => h(StatusPill, { status: row.status || 'disabled' }) },
  { title: '最近登录', key: 'lastLoginAt', ellipsis: { tooltip: true } },
  {
    title: '操作',
    key: 'actions',
    width: 210,
    render(row) {
      return h('div', { class: 'flex gap-2' }, [
        h(
          NButton,
          {
            size: 'small',
            secondary: true,
            onClick: () => openEdit(row),
          },
          { default: () => '编辑' },
        ),
        h(
          NPopconfirm,
          {
            onPositiveClick: () => toggleStatus(row),
          },
          {
            trigger: () => h(NButton, { size: 'small', type: row.status === 'active' ? 'warning' : 'primary', secondary: true }, { default: () => (row.status === 'active' ? '禁用' : '启用') }),
            default: () => `确认${row.status === 'active' ? '禁用' : '启用'} ${row.displayName}？`,
          },
        ),
      ]);
    },
  },
];

async function loadData() {
  loading.value = true;
  try {
    users.value = await getUsers();
    errorMessage.value = '';
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '用户列表加载失败');
    message.error(errorMessage.value);
  } finally {
    loading.value = false;
  }
}

function openCreate() {
  editingUser.value = null;
  Object.assign(form, { username: '', password: '', displayName: '', email: '', role: 'viewer', status: 'active' });
  drawerVisible.value = true;
}

function openEdit(user: ManagedUser) {
  editingUser.value = user;
  Object.assign(form, {
    username: user.username,
    password: '',
    displayName: user.displayName,
    email: user.email || '',
    role: user.roles[0] || 'viewer',
    status: user.status || 'active',
  });
  drawerVisible.value = true;
}

async function submitUser() {
  if (!form.username || !form.displayName || (!editingUser.value && form.password.length < 8)) {
    message.warning('请填写账号、显示名称，并设置至少 8 位初始密码');
    return;
  }

  saving.value = true;
  const payload = {
    username: form.username,
    password: form.password || undefined,
    displayName: form.displayName,
    email: form.email,
    role: form.role,
    status: form.status,
  };

  if (editingUser.value) {
    try {
      const savedUser = await updateUser(editingUser.value.userId, payload);
      users.value = users.value.map((user) => (user.userId === savedUser.userId ? savedUser : user));
      message.success('用户信息已更新');
      drawerVisible.value = false;
    } catch (error) {
      message.error(getErrorMessage(error, '用户信息更新失败'));
    } finally {
      saving.value = false;
    }
  } else {
    try {
      const createdUser = await createUser(payload);
      users.value.unshift(createdUser);
      message.success('用户已新增');
      drawerVisible.value = false;
    } catch (error) {
      message.error(getErrorMessage(error, '用户新增失败'));
    } finally {
      saving.value = false;
    }
  }
}

async function toggleStatus(user: ManagedUser) {
  const nextStatus = user.status === 'active' ? 'disabled' : 'active';
  try {
    const updatedUser = await updateUserStatus(user.userId, nextStatus);
    user.status = updatedUser.status || nextStatus;
    message.success(`${user.displayName} 已${nextStatus === 'active' ? '启用' : '禁用'}`);
  } catch (error) {
    message.error(getErrorMessage(error, '用户状态更新失败'));
  }
}

onMounted(loadData);
</script>

<template>
  <div>
    <PageHeader title="用户管理" subtitle="管理系统用户、角色与启用状态，数据来自后端真实 /api/users 与 /api/roles 接口。">
      <template #actions>
        <n-button secondary :loading="loading" @click="loadData">
          <template #icon>
            <RefreshCw :size="16" />
          </template>
          刷新
        </n-button>
        <n-button type="primary" @click="openCreate">
          <template #icon>
            <Plus :size="16" />
          </template>
          新增用户
        </n-button>
      </template>
    </PageHeader>

    <ErrorBanner :message="errorMessage" @retry="loadData" />

    <section class="glass-panel rounded-lg p-5">
      <div class="mb-5 flex items-center justify-between">
        <div class="flex items-center gap-3">
          <div class="grid h-10 w-10 place-items-center rounded-lg bg-emerald-100/12 text-emerald-100">
            <ShieldCheck :size="20" />
          </div>
          <div>
            <h2 class="text-base font-semibold text-primary">用户列表</h2>
            <p class="text-xs text-muted">管理员、分析师、查看者角色示例</p>
          </div>
        </div>
      </div>
      <n-data-table :columns="columns" :data="users" :loading="loading" :bordered="false" :pagination="{ pageSize: 8 }" />
    </section>

    <n-drawer v-model:show="drawerVisible" :width="420">
      <n-drawer-content :title="editingUser ? '编辑用户' : '新增用户'" closable>
        <n-form label-placement="top">
          <n-form-item label="账号">
            <n-input v-model:value="form.username" placeholder="请输入登录账号" />
          </n-form-item>
          <n-form-item v-if="!editingUser" label="初始密码">
            <n-input v-model:value="form.password" type="password" show-password-on="click" placeholder="至少 8 位，不写入仓库" />
          </n-form-item>
          <n-form-item label="显示名称">
            <n-input v-model:value="form.displayName" placeholder="请输入显示名称" />
          </n-form-item>
          <n-form-item label="邮箱">
            <n-input v-model:value="form.email" placeholder="请输入邮箱" />
          </n-form-item>
          <n-form-item label="角色">
            <n-select v-model:value="form.role" :options="roleOptions" />
          </n-form-item>
          <n-form-item label="状态">
            <n-switch v-model:value="form.status" checked-value="active" unchecked-value="disabled">
              <template #checked>启用</template>
              <template #unchecked>禁用</template>
            </n-switch>
          </n-form-item>
        </n-form>
        <template #footer>
          <div class="flex justify-end gap-3">
            <n-button @click="drawerVisible = false">取消</n-button>
            <n-button type="primary" :loading="saving" @click="submitUser">
              <template #icon>
                <Edit3 :size="16" />
              </template>
              保存
            </n-button>
          </div>
        </template>
      </n-drawer-content>
    </n-drawer>
  </div>
</template>
