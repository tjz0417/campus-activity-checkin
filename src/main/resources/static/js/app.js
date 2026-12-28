const state = {
    token: localStorage.getItem('cam_token') || null,
    user: JSON.parse(localStorage.getItem('cam_user') || 'null'),
    deviceId: localStorage.getItem('cam_device_id') || (() => {
        const id = 'dev-' + Math.random().toString(36).slice(2, 10);
        localStorage.setItem('cam_device_id', id);
        return id;
    })(),
    categories: [],
    currentTab: 'discover',
    checkinTarget: null,
    polygonVertices: [],
    organizerActivitiesCache: [],
    liveQrTimer: null,
    liveQrActivityId: null,
};

const MAP_BOUNDS = {
    minLat: 31.2275,
    maxLat: 31.2345,
    minLng: 121.4690,
    maxLng: 121.4795,
};

const LANDMARKS = [
    { name: '学术大礼堂', lat: 31.2304, lng: 121.4737 },
    { name: '东区田径场', lat: 31.2330, lng: 121.4765 },
    { name: '信息楼 B302', lat: 31.2292, lng: 121.4712 },
    { name: '学生活动中心', lat: 31.2315, lng: 121.4721 },
];

document.addEventListener('DOMContentLoaded', async () => {
    bindCanvasEvents();
    await loadCategories();
    if (state.token) {
        try {
            const me = await api('/api/auth/me');
            state.user = me.user;
            localStorage.setItem('cam_user', JSON.stringify(me.user));
        } catch {
            logout(false);
        }
    }
    renderHeader();
    switchTab('discover');
});

function escapeHtml(str) {
    if (str === null || str === undefined) return '';
    return String(str)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

function fmtTime(t) {
    if (!t) return '-';
    return String(t).replace('T', ' ').slice(0, 16);
}

function showToast(msg, type = 'info') {
    const el = document.getElementById('toast');
    el.textContent = msg;
    el.className = `toast ${type}`;
    clearTimeout(window.__toastTimer);
    window.__toastTimer = setTimeout(() => el.classList.add('hidden'), 3800);
}

async function api(url, options = {}) {
    const headers = Object.assign({}, options.headers || {});
    if (state.token) headers['Authorization'] = 'Bearer ' + state.token;
    if (!(options.body instanceof FormData) && options.body && !headers['Content-Type']) {
        headers['Content-Type'] = 'application/json';
    }
    const resp = await fetch(url, { ...options, headers });
    const data = await resp.json().catch(() => ({}));
    if (!resp.ok) {
        throw new Error(data.message || `请求失败 (${resp.status})`);
    }
    return data;
}

async function downloadCsv(url, filename) {
    try {
        const resp = await fetch(url, {
            headers: state.token ? { Authorization: 'Bearer ' + state.token } : {},
        });
        if (!resp.ok) throw new Error('导出失败 (' + resp.status + ')');
        const blob = await resp.blob();
        const link = document.createElement('a');
        link.href = URL.createObjectURL(blob);
        link.download = filename;
        link.click();
        URL.revokeObjectURL(link.href);
        showToast('CSV 文件已开始下载！', 'success');
    } catch (err) {
        showToast(err.message, 'error');
    }
}

function renderHeader() {
    const nav = document.getElementById('navLinks');
    const userBox = document.getElementById('userBox');
    const role = state.user?.role;

    const tabs = [{ id: 'discover', label: '活动广场' }];
    if (role === 'STUDENT') tabs.push({ id: 'student', label: '我的中心' });
    if (role === 'ORGANIZER' || role === 'ADMIN') tabs.push({ id: 'organizer', label: '组织者工作台' });
    if (role === 'ADMIN') tabs.push({ id: 'admin', label: '管理员后台' });
    if (role === 'ORGANIZER' || role === 'ADMIN') tabs.push({ id: 'lab', label: '实验验证台' });

    nav.innerHTML = tabs.map(t =>
        `<button class="nav-btn ${state.currentTab === t.id ? 'active' : ''}" onclick="switchTab('${t.id}')">${t.label}</button>`
    ).join('');

    if (state.user) {
        const roleLabel = { STUDENT: '学生', ORGANIZER: '活动组织者', ADMIN: '系统管理员' }[role] || role;
        userBox.innerHTML = `
            <span class="role-pill">${roleLabel}</span>
            <strong>${escapeHtml(state.user.fullName)}</strong>
            <button class="btn small" onclick="logout(true)">退出</button>
        `;
    } else {
        userBox.innerHTML = `<button class="btn primary small" onclick="openAuthModal('login')">登录 / 注册</button>`;
    }
}

function switchTab(tabId) {
    state.currentTab = tabId;
    document.querySelectorAll('.tab-panel').forEach(p => p.classList.add('hidden'));
    const target = document.getElementById('tab-' + tabId);
    if (target) target.classList.remove('hidden');
    renderHeader();

    if (tabId === 'discover') loadPublicActivities();
    if (tabId === 'student') loadStudentCenter();
    if (tabId === 'organizer') loadOrganizerWorkspace();
    if (tabId === 'admin') loadAdminDashboard();
}

// ==================== Auth ====================
function openAuthModal(mode = 'login') {
    setAuthMode(mode);
    document.getElementById('authModal').classList.remove('hidden');
}

function closeModal(id) {
    document.getElementById(id).classList.add('hidden');
}

function setAuthMode(mode) {
    document.getElementById('loginForm').classList.toggle('hidden', mode !== 'login');
    document.getElementById('registerForm').classList.toggle('hidden', mode !== 'register');
    document.getElementById('authTabLogin').classList.toggle('active', mode === 'login');
    document.getElementById('authTabRegister').classList.toggle('active', mode === 'register');
}

function fillDemo(u, p) {
    document.getElementById('loginUsername').value = u;
    document.getElementById('loginPassword').value = p;
}

async function submitLogin(e) {
    e.preventDefault();
    try {
        const res = await api('/api/auth/login', {
            method: 'POST',
            body: JSON.stringify({
                username: document.getElementById('loginUsername').value,
                password: document.getElementById('loginPassword').value,
            }),
        });
        state.token = res.token;
        state.user = res.user;
        localStorage.setItem('cam_token', res.token);
        localStorage.setItem('cam_user', JSON.stringify(res.user));
        closeModal('authModal');
        showToast(`欢迎回来，${res.user.fullName}！`, 'success');
        renderHeader();
        switchTab('discover');
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function submitRegister(e) {
    e.preventDefault();
    try {
        const res = await api('/api/auth/register', {
            method: 'POST',
            body: JSON.stringify({
                username: document.getElementById('regUsername').value,
                password: document.getElementById('regPassword').value,
                fullName: document.getElementById('regFullName').value,
                studentNo: document.getElementById('regStudentNo').value,
                department: document.getElementById('regDepartment').value,
            }),
        });
        state.token = res.token;
        state.user = res.user;
        localStorage.setItem('cam_token', res.token);
        localStorage.setItem('cam_user', JSON.stringify(res.user));
        closeModal('authModal');
        showToast('注册成功并已自动登录！', 'success');
        renderHeader();
        switchTab('discover');
    } catch (err) {
        showToast(err.message, 'error');
    }
}

function logout(notify = true) {
    state.token = null;
    state.user = null;
    localStorage.removeItem('cam_token');
    localStorage.removeItem('cam_user');
    renderHeader();
    switchTab('discover');
    if (notify) showToast('已退出登录');
}

// ==================== Categories & Discover ====================
async function loadCategories() {
    try {
        const res = await api('/api/categories');
        state.categories = res.data || [];
        const sel = document.getElementById('filterCategory');
        sel.innerHTML = '<option value="">全部分类</option>' +
            state.categories.map(c => `<option value="${c.id}">${escapeHtml(c.name)}</option>`).join('');
    } catch {}
}

async function loadPublicActivities() {
    const kw = document.getElementById('searchKeyword').value.trim();
    const cat = document.getElementById('filterCategory').value;
    const tf = document.getElementById('filterTime').value;
    const params = new URLSearchParams();
    if (kw) params.set('keyword', kw);
    if (cat) params.set('categoryId', cat);
    if (tf && tf !== 'ALL') params.set('timeFilter', tf);

    const grid = document.getElementById('activityGrid');
    try {
        const res = await api('/api/activities?' + params.toString());
        const list = res.data || [];
        window.__publicActivities = list;
        if (!list.length) {
            grid.innerHTML = '<div class="panel muted">暂无符合条件的校园活动。</div>';
            return;
        }
        grid.innerHTML = list.map(renderActivityCard).join('');
    } catch (err) {
        grid.innerHTML = `<div class="panel muted">${escapeHtml(err.message)}</div>`;
    }
}

function renderActivityCard(a) {
    const pct = Math.min(100, Math.round((a.registeredCount / Math.max(1, a.maxCapacity)) * 100));
    const myReg = a.myRegistration;
    const isRegistered = myReg && myReg.status === 'REGISTERED';
    const isStudent = state.user?.role === 'STUDENT';
    const isManager = state.user && (state.user.role === 'ADMIN' || (state.user.role === 'ORGANIZER' && a.organizerId === state.user.id));

    let actionBtn = '';
    if (!state.user) {
        actionBtn = `<button class="btn primary small" onclick="openAuthModal('login')">登录后报名</button>`;
    } else if (isStudent) {
        if (isRegistered) {
            if (myReg.checkedIn) {
                actionBtn = `<span class="badge approved">已签到</span>`;
            } else {
                if (a.checkinOpen) {
                    actionBtn += `<button class="btn success small" onclick="openCheckinById(${a.id})">现场签到</button>`;
                }
                actionBtn += `<button class="btn small danger-outline" onclick="cancelReg(${a.id})">取消报名</button>`;
            }
        } else if (a.remainingSeats === 0) {
            if (a.myWaitlist && a.myWaitlist.status === 'WAITING') {
                actionBtn = `<button class="btn small danger-outline" onclick="leaveWaitlist(${a.id})">候补第 ${a.myWaitlist.position} 位 · 退出</button>`;
            } else {
                actionBtn = `<button class="btn small" style="border-color:#d97706;color:#b45309;" onclick="joinWaitlist(${a.id})">名额已满 · 加入候补</button>`;
            }
        } else {
            actionBtn = `<button class="btn primary small" onclick="registerActivity(${a.id})">立即报名</button>`;
        }
    } else if (isManager) {
        if (a.checkinOpen) {
            actionBtn = `<button class="btn primary small" onclick="openLiveQrModal(${a.id})">动态签到码大屏</button>`;
        } else if (a.status === 'APPROVED') {
            actionBtn = `<button class="btn success small" onclick="openCheckInPrompt(${a.id})">开启签到</button>`;
        }
    } else if (state.user.role === 'ORGANIZER') {
        actionBtn = `<span class="badge">其他组织者活动（权限隔离）</span>`;
    }

    const posterHtml = a.posterUrl
        ? `<img src="${escapeHtml(a.posterUrl)}" alt="poster" />`
        : `<span>${escapeHtml(a.categoryName)} · ${escapeHtml(a.locationName)}</span>`;

    const fenceBadge = a.fenceType === 'POLYGON'
        ? `<span class="badge" style="background:#ede9fe;color:#5b21b6;">多边形围栏</span>`
        : `<span class="badge">圆形围栏 ${a.fenceRadiusMeters}m</span>`;

    return `
        <div class="card">
            <div class="card-poster">${posterHtml}</div>
            <div class="card-body">
                <div class="meta-row">
                    <span class="badge">${escapeHtml(a.categoryName)}</span>
                    ${fenceBadge}
                    ${a.checkinOpen ? `<span class="badge checkin-open">${a.dynamicCheckinEnabled ? '30s动态码签到中' : '签到已开启'}${a.checkinCode ? ' · ' + escapeHtml(a.checkinCode) : ''}</span>` : ''}
                </div>
                <h3 class="card-title">${escapeHtml(a.title)}</h3>
                <div class="muted">${escapeHtml(a.description.slice(0, 72))}${a.description.length > 72 ? '...' : ''}</div>
                <div class="meta-row">
                    <span>地点：${escapeHtml(a.locationName)}</span>
                    <span>主办：${escapeHtml(a.organizerName)}</span>
                </div>
                <div class="meta-row">
                    <span>时间：${fmtTime(a.eventStartTime)} ~ ${fmtTime(a.eventEndTime)}</span>
                </div>
                <div>
                    <div class="meta-row" style="justify-content:space-between;margin-bottom:4px;">
                        <span>已报名 ${a.registeredCount} / ${a.maxCapacity}</span>
                        <span>剩余 ${a.remainingSeats}${a.waitlistCount > 0 ? ` · 候补 ${a.waitlistCount} 人` : ''}</span>
                    </div>
                    <div class="progress-wrap"><div class="progress-bar" style="width:${pct}%"></div></div>
                </div>
                <div class="card-actions">
                    <button class="btn small" onclick="openActivityDetail(${a.id})">查看详情</button>
                    ${actionBtn}
                </div>
            </div>
        </div>
    `;
}

async function openActivityDetail(id) {
    try {
        const res = await api(`/api/activities/${id}`);
        const a = res.data;
        document.getElementById('detailModalTitle').textContent = a.title;

        const noticesHtml = (a.notices && a.notices.length)
            ? a.notices.map(n => `<div class="item-row"><div><strong>${escapeHtml(n.title)}</strong><div class="muted">${escapeHtml(n.content)}</div></div><span class="muted">${fmtTime(n.createdAt)}</span></div>`).join('')
            : '<div class="muted">暂无活动通知</div>';

        const reviewsHtml = (a.reviews && a.reviews.length)
            ? a.reviews.map(r => `<div class="item-row"><div><strong>${escapeHtml(r.studentName)}</strong> · ${'★'.repeat(r.rating)}<div class="muted">${escapeHtml(r.comment || '无文字评价')}</div></div><span class="muted">${fmtTime(r.createdAt)}</span></div>`).join('')
            : '<div class="muted">暂无学生评价</div>';

        const canReview = state.user?.role === 'STUDENT' && a.myRegistration && a.myRegistration.status === 'REGISTERED';
        const reviewFormHtml = canReview ? `
            <form onsubmit="submitReview(event, ${a.id})" style="margin-top:12px;padding-top:12px;border-top:1px solid var(--border);">
                <h4>发表我的活动评分与评价</h4>
                <div class="inline-form">
                    <label>评分
                        <select id="rvRating">
                            <option value="5">5 星（非常满意）</option>
                            <option value="4">4 星（满意）</option>
                            <option value="3">3 星（一般）</option>
                            <option value="2">2 星（较差）</option>
                            <option value="1">1 星（很不满意）</option>
                        </select>
                    </label>
                    <label style="flex:1;">评价内容 <input id="rvComment" placeholder="分享你的活动体验..." /></label>
                    <button class="btn primary" type="submit">提交评价</button>
                </div>
            </form>
        ` : '';

        const fenceDesc = a.fenceType === 'POLYGON'
            ? `多边形区域（射线法校验，中心参考点 ${a.fenceLat.toFixed(6)}, ${a.fenceLng.toFixed(6)}）`
            : `圆形区域（中心 ${a.fenceLat.toFixed(6)}, ${a.fenceLng.toFixed(6)}，允许半径 ${a.fenceRadiusMeters} 米）`;

        document.getElementById('detailModalBody').innerHTML = `
            ${a.posterUrl ? `<img src="${escapeHtml(a.posterUrl)}" style="width:100%;max-height:240px;object-fit:cover;border-radius:10px;margin-bottom:12px;" />` : ''}
            <p>${escapeHtml(a.description)}</p>
            <div class="panel" style="background:#f8fafc;margin-bottom:14px;">
                <div><strong>活动地点：</strong>${escapeHtml(a.locationName)}</div>
                <div><strong>电子围栏：</strong>${fenceDesc}</div>
                <div><strong>报名时间：</strong>${fmtTime(a.regStartTime)} ~ ${fmtTime(a.regEndTime)}</div>
                <div><strong>举办时间：</strong>${fmtTime(a.eventStartTime)} ~ ${fmtTime(a.eventEndTime)}</div>
                <div><strong>名额情况：</strong>${a.registeredCount} / ${a.maxCapacity}（剩余 ${a.remainingSeats}，候补 ${a.waitlistCount || 0} 人）</div>
                <div><strong>签到模式：</strong>${a.checkinOpen ? (a.dynamicCheckinEnabled ? '30秒滚动动态 TOTP 码已开启' : '静态限时签到码已开启') + '（截止 ' + fmtTime(a.checkinCodeExpiresAt) + '）' : '未开启'}</div>
                ${a.checkinOpen && a.checkinCode ? `<div style="margin-top:6px;"><strong>当前现场签到码：</strong><code style="font-size:15px;font-weight:700;color:#1d4ed8;">${escapeHtml(a.checkinCode)}</code> <button class="btn primary small" style="margin-left:8px;" onclick="openLiveQrModal(${a.id})">打开动态签到码大屏</button></div>` : ''}
            </div>
            <h4>活动通知</h4>
            ${noticesHtml}
            <h4 style="margin-top:16px;">学生评价 (${(a.reviews || []).length})</h4>
            ${reviewsHtml}
            ${reviewFormHtml}
        `;
        document.getElementById('detailModal').classList.remove('hidden');
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function registerActivity(id) {
    try {
        await api(`/api/activities/${id}/register`, { method: 'POST' });
        showToast('报名成功！', 'success');
        loadPublicActivities();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function joinWaitlist(id) {
    try {
        const res = await api(`/api/activities/${id}/waitlist`, { method: 'POST' });
        showToast(res.message || '已加入候补队列！', 'success');
        loadPublicActivities();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function leaveWaitlist(id) {
    try {
        await api(`/api/activities/${id}/waitlist`, { method: 'DELETE' });
        showToast('已退出候补队列');
        if (state.currentTab === 'student') loadStudentCenter();
        else loadPublicActivities();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function cancelReg(id) {
    if (!confirm('确定要取消该活动的报名吗？若有候补同学将自动按顺序递补！')) return;
    try {
        const res = await api(`/api/activities/${id}/register`, { method: 'DELETE' });
        showToast(res.message || '已取消报名', 'success');
        if (state.currentTab === 'student') loadStudentCenter();
        else loadPublicActivities();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function submitReview(e, activityId) {
    e.preventDefault();
    try {
        await api(`/api/activities/${activityId}/reviews`, {
            method: 'POST',
            body: JSON.stringify({
                rating: Number(document.getElementById('rvRating').value),
                comment: document.getElementById('rvComment').value,
            }),
        });
        showToast('评价提交成功！', 'success');
        openActivityDetail(activityId);
    } catch (err) {
        showToast(err.message, 'error');
    }
}

// ==================== Student Center & Geofence Check-in ====================
async function loadStudentCenter() {
    try {
        const res = await api('/api/student/registrations');
        const regs = res.registrations || [];
        const waitlists = res.waitlists || [];
        const notices = res.notices || [];
        window.__studentRegs = regs;

        document.getElementById('studentRegList').innerHTML = regs.length ? regs.map(r => `
            <div class="item-row">
                <div>
                    <strong>${escapeHtml(r.activityTitle)}</strong>
                    <div class="muted">地点：${escapeHtml(r.locationName)} · ${r.fenceType === 'POLYGON' ? '多边形围栏' : '圆形围栏 ' + r.fenceRadiusMeters + 'm'}</div>
                    <div class="muted">报名状态：${r.status === 'REGISTERED' ? '已报名' : '已取消'} | 签到状态：${r.checkedIn ? `已签到（距中心 ${r.checkinDistanceMeters}m，${fmtTime(r.checkinTime)}）` : '未签到'}</div>
                </div>
                <div class="btn-row">
                    <button class="btn small" onclick="openActivityDetail(${r.activityId})">详情/评价</button>
                    ${r.status === 'REGISTERED' && !r.checkedIn && r.checkinOpen
                        ? `<button class="btn success small" onclick="openCheckinFromStudent(${r.activityId})">去签到</button>` : ''}
                    ${r.status === 'REGISTERED' && !r.checkedIn
                        ? `<button class="btn small danger-outline" onclick="cancelReg(${r.activityId})">取消报名</button>` : ''}
                </div>
            </div>
        `).join('') : '<div class="muted">您还没有报名任何活动。</div>';

        document.getElementById('studentWaitlistList').innerHTML = waitlists.length ? waitlists.map(w => `
            <div class="item-row">
                <div>
                    <strong>${escapeHtml(w.activityTitle)}</strong>
                    <div class="muted">状态：${w.status === 'WAITING' ? '排队候补中' : w.status === 'PROMOTED' ? '已自动递补成功！' : '已取消'} | 加入时间：${fmtTime(w.createdAt)}</div>
                </div>
                ${w.status === 'WAITING' ? `<button class="btn small danger-outline" onclick="leaveWaitlist(${w.activityId})">退出候补</button>` : ''}
            </div>
        `).join('') : '<div class="muted">暂无候补记录。</div>';

        document.getElementById('studentNoticeList').innerHTML = notices.length ? notices.map(n => `
            <div class="item-row">
                <div>
                    <div class="badge">${escapeHtml(n.activityTitle)}</div>
                    <div style="font-weight:700;margin-top:4px;">${escapeHtml(n.title)}</div>
                    <div class="muted">${escapeHtml(n.content)}</div>
                    <div class="muted" style="font-size:11px;margin-top:4px;">${fmtTime(n.createdAt)}</div>
                </div>
            </div>
        `).join('') : '<div class="muted">暂无活动通知。</div>';
    } catch (err) {
        showToast(err.message, 'error');
    }
}

function openCheckinById(activityId) {
    const a = (window.__publicActivities || []).find(x => x.id === activityId);
    if (a) openCheckinModal(a);
}

function openCheckinFromStudent(activityId) {
    const r = (window.__studentRegs || []).find(x => x.activityId === activityId);
    if (r) {
        openCheckinModal({
            id: r.activityId,
            title: r.activityTitle,
            fenceType: r.fenceType,
            fenceLat: r.fenceLat,
            fenceLng: r.fenceLng,
            fenceRadiusMeters: r.fenceRadiusMeters,
            fencePolygonJson: r.fencePolygonJson,
            dynamicCheckinEnabled: r.dynamicCheckinEnabled,
        });
    }
}

function openCheckinModal(a) {
    let polygon = [];
    if (a.fenceType === 'POLYGON' && a.fencePolygonJson) {
        try { polygon = JSON.parse(a.fencePolygonJson); } catch {}
    }
    state.checkinTarget = {
        activityId: a.id,
        title: a.title,
        fenceType: a.fenceType || 'CIRCLE',
        fenceLat: a.fenceLat,
        fenceLng: a.fenceLng,
        fenceRadius: a.fenceRadiusMeters,
        polygon,
        dynamicMode: !!a.dynamicCheckinEnabled,
    };
    document.getElementById('ciActivityId').value = a.id;
    document.getElementById('checkinModalTitle').textContent = `现场电子围栏签到 - ${a.title}`;
    const fenceTxt = state.checkinTarget.fenceType === 'POLYGON'
        ? `<strong>多边形电子围栏</strong>（${polygon.length} 顶点 · 后端射线法强校验）`
        : `<strong>圆形电子围栏</strong>（中心 ${a.fenceLat.toFixed(6)}, ${a.fenceLng.toFixed(6)}，允许半径 ${a.fenceRadiusMeters} 米）`;
    document.getElementById('ciFenceBanner').innerHTML =
        `${fenceTxt}<br/>签到安全：${state.checkinTarget.dynamicMode ? '30 秒滚动动态 TOTP 码' : '限时签到码'} + 请求防重放 Nonce + 同设备防代签风控。`;
    document.getElementById('ciCode').value = '';
    document.getElementById('ciDeviceId').value = state.deviceId;
    simulateInsideFence();
    document.getElementById('checkinModal').classList.remove('hidden');
}

function simulateInsideFence() {
    if (!state.checkinTarget) return;
    document.getElementById('ciLat').value = (state.checkinTarget.fenceLat + 0.00012).toFixed(6);
    document.getElementById('ciLng').value = (state.checkinTarget.fenceLng + 0.00010).toFixed(6);
    redrawCheckinFenceMap();
}

function simulateOutsideFence() {
    if (!state.checkinTarget) return;
    document.getElementById('ciLat').value = (state.checkinTarget.fenceLat + 0.0022).toFixed(6);
    document.getElementById('ciLng').value = (state.checkinTarget.fenceLng + 0.0020).toFixed(6);
    redrawCheckinFenceMap();
}

function useBrowserGeolocation() {
    if (!navigator.geolocation) {
        showToast('当前浏览器不支持地理定位 API', 'error');
        return;
    }
    navigator.geolocation.getCurrentPosition(pos => {
        document.getElementById('ciLat').value = pos.coords.latitude.toFixed(6);
        document.getElementById('ciLng').value = pos.coords.longitude.toFixed(6);
        redrawCheckinFenceMap();
        showToast('已获取浏览器定位坐标', 'success');
    }, () => {
        showToast('定位权限被拒绝或获取失败，可在地图上点击模拟坐标', 'error');
    });
}

async function submitCheckIn(e) {
    e.preventDefault();
    const id = document.getElementById('ciActivityId').value;
    const nonce = 'nonce-' + Date.now() + '-' + Math.random().toString(36).slice(2, 10);
    try {
        const res = await api(`/api/activities/${id}/checkin`, {
            method: 'POST',
            headers: {
                'X-Request-Timestamp': String(Date.now()),
                'X-Request-Nonce': nonce,
            },
            body: JSON.stringify({
                code: document.getElementById('ciCode').value.trim(),
                lat: Number(document.getElementById('ciLat').value),
                lng: Number(document.getElementById('ciLng').value),
                deviceId: document.getElementById('ciDeviceId').value.trim() || state.deviceId,
            }),
        });
        closeModal('checkinModal');
        showToast(`签到成功！[${res.data.fenceType}] 距中心 ${res.data.distanceMeters} 米（防重放与围栏校验通过）`, 'success');
        if (state.currentTab === 'student') loadStudentCenter();
        else loadPublicActivities();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

// ==================== Organizer Workspace & Live Dynamic QR ====================
async function loadOrganizerWorkspace() {
    const container = document.getElementById('organizerActivityList');
    try {
        const res = await api('/api/activities/mine');
        const list = res.data || [];
        state.organizerActivitiesCache = list;
        if (!list.length) {
            container.innerHTML = '<div class="panel muted">您尚未创建任何活动，点击右上角“发布新活动”开始！</div>';
            return;
        }
        container.innerHTML = list.map(a => `
            <div class="panel">
                <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:12px;flex-wrap:wrap;">
                    <div>
                        <div class="meta-row" style="margin-bottom:6px;">
                            <span class="badge ${statusBadgeClass(a.status)}">${statusLabel(a.status)}</span>
                            <span class="badge">${escapeHtml(a.categoryName)}</span>
                            <span class="badge">${a.fenceType === 'POLYGON' ? '多边形围栏' : '圆形 ' + a.fenceRadiusMeters + 'm'}</span>
                            <span class="badge">报名 ${a.registeredCount}/${a.maxCapacity}${a.waitlistCount > 0 ? ' · 候补' + a.waitlistCount : ''}</span>
                            ${a.checkinOpen ? `<span class="badge checkin-open">${a.dynamicCheckinEnabled ? '30s动态TOTP' : '静态码'}: ${escapeHtml(a.checkinCode)}</span>` : ''}
                        </div>
                        <h3 style="margin:0 0 6px;">${escapeHtml(a.title)}</h3>
                        <div class="muted">地点：${escapeHtml(a.locationName)} | 时间：${fmtTime(a.eventStartTime)} ~ ${fmtTime(a.eventEndTime)}</div>
                        ${a.reviewRemark ? `<div class="muted">审核备注：${escapeHtml(a.reviewRemark)}</div>` : ''}
                    </div>
                    <div class="btn-row">
                        ${(a.status === 'REJECTED' || a.status === 'PENDING_APPROVAL')
                            ? `<button class="btn small primary" onclick="openEditActivityModal(${a.id})">编辑重提</button>` : ''}
                        <button class="btn small" onclick="viewRoster(${a.id}, '${escapeHtml(a.title)}')">报名名单</button>
                        <button class="btn small" onclick="downloadCsv('/api/activities/${a.id}/roster/export', 'activity-${a.id}-roster.csv')">导出 CSV</button>
                        <button class="btn small" onclick="viewStats(${a.id})">统计与评价</button>
                        <button class="btn small" onclick="promptNotice(${a.id})">发布通知</button>
                        ${a.status === 'APPROVED' ? (a.checkinOpen
                            ? `<button class="btn small primary" onclick="openLiveQrModal(${a.id})">动态签到码大屏</button>
                               <button class="btn small" onclick="openCheckInPrompt(${a.id})">切换/重置签到</button>
                               <button class="btn small danger-outline" onclick="closeCheckIn(${a.id})">关闭签到</button>`
                            : `<button class="btn small success" onclick="openCheckInPrompt(${a.id})">开启现场签到</button>`) : ''}
                    </div>
                </div>
            </div>
        `).join('');
    } catch (err) {
        container.innerHTML = `<div class="panel muted">${escapeHtml(err.message)}</div>`;
    }
}

function openCreateActivityModal() {
    document.getElementById('caEditId').value = '';
    document.getElementById('createActivityTitle').textContent = '创建校园活动（支持圆形/多边形电子围栏）';
    document.getElementById('btnSubmitActivity').textContent = '提交管理员审核';
    populateCategorySelect();

    const now = new Date();
    const toLocalInput = (d) => new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
    document.getElementById('caTitle').value = '';
    document.getElementById('caLocation').value = '';
    document.getElementById('caDesc').value = '';
    document.getElementById('caCapacity').value = 50;
    document.getElementById('caRegStart').value = toLocalInput(now);
    document.getElementById('caRegEnd').value = toLocalInput(new Date(now.getTime() + 3 * 86400000));
    document.getElementById('caEventStart').value = toLocalInput(new Date(now.getTime() + 4 * 86400000));
    document.getElementById('caEventEnd').value = toLocalInput(new Date(now.getTime() + 4 * 86400000 + 7200000));
    document.getElementById('caPosterUrl').value = '';
    document.getElementById('caPosterPreview').textContent = '暂未上传海报';
    document.getElementById('caFenceType').value = 'CIRCLE';
    document.getElementById('caLat').value = '31.230400';
    document.getElementById('caLng').value = '121.473700';
    document.getElementById('caRadius').value = '100';
    state.polygonVertices = [];
    onFenceTypeChange();
    document.getElementById('createActivityModal').classList.remove('hidden');
}

function openEditActivityModal(id) {
    const a = state.organizerActivitiesCache.find(x => x.id === id);
    if (!a) return;
    populateCategorySelect();
    document.getElementById('caEditId').value = a.id;
    document.getElementById('createActivityTitle').textContent = `修改并重新提交审核 - #${a.id}`;
    document.getElementById('btnSubmitActivity').textContent = '保存并重新提交审核';
    document.getElementById('caTitle').value = a.title;
    document.getElementById('caCategory').value = a.categoryId;
    document.getElementById('caLocation').value = a.locationName;
    document.getElementById('caCapacity').value = a.maxCapacity;
    document.getElementById('caDesc').value = a.description;
    document.getElementById('caRegStart').value = String(a.regStartTime).slice(0, 16);
    document.getElementById('caRegEnd').value = String(a.regEndTime).slice(0, 16);
    document.getElementById('caEventStart').value = String(a.eventStartTime).slice(0, 16);
    document.getElementById('caEventEnd').value = String(a.eventEndTime).slice(0, 16);
    document.getElementById('caPosterUrl').value = a.posterUrl || '';
    document.getElementById('caPosterPreview').innerHTML = a.posterUrl ? `<img src="${escapeHtml(a.posterUrl)}" />` : '暂未上传海报';
    document.getElementById('caFenceType').value = a.fenceType || 'CIRCLE';
    document.getElementById('caLat').value = a.fenceLat.toFixed(6);
    document.getElementById('caLng').value = a.fenceLng.toFixed(6);
    document.getElementById('caRadius').value = a.fenceRadiusMeters;
    state.polygonVertices = [];
    if (a.fenceType === 'POLYGON' && a.fencePolygonJson) {
        try { state.polygonVertices = JSON.parse(a.fencePolygonJson); } catch {}
    }
    onFenceTypeChange();
    document.getElementById('createActivityModal').classList.remove('hidden');
}

function populateCategorySelect() {
    const sel = document.getElementById('caCategory');
    sel.innerHTML = state.categories.map(c => `<option value="${c.id}">${escapeHtml(c.name)}</option>`).join('');
}

function onFenceTypeChange() {
    const mode = document.getElementById('caFenceType').value;
    document.getElementById('caCircleControls').classList.toggle('hidden', mode !== 'CIRCLE');
    document.getElementById('caPolygonControls').classList.toggle('hidden', mode !== 'POLYGON');
    document.getElementById('createMapHint').textContent = mode === 'POLYGON'
        ? '多边形模式：依次点击校园地图添加电子围栏顶点（至少 3 个顶点）：'
        : '圆形模式：点击下方校园电子围栏地图直接拾取活动中心坐标：';
    updatePolyInfo();
    redrawCreateFenceMap();
}

function presetStadiumPolygon() {
    state.polygonVertices = [
        { lat: 31.2323, lng: 121.4754 },
        { lat: 31.2323, lng: 121.4776 },
        { lat: 31.2337, lng: 121.4776 },
        { lat: 31.2337, lng: 121.4754 },
    ];
    updatePolyInfo();
    redrawCreateFenceMap();
}

function undoPolygonVertex() {
    state.polygonVertices.pop();
    updatePolyInfo();
    redrawCreateFenceMap();
}

function clearPolygonVertices() {
    state.polygonVertices = [];
    updatePolyInfo();
    redrawCreateFenceMap();
}

function updatePolyInfo() {
    const el = document.getElementById('caPolyInfo');
    if (el) el.textContent = `当前已绘制 ${state.polygonVertices.length} 个顶点（至少需要 3 个顶点）`;
}

async function uploadPosterFile() {
    const input = document.getElementById('caPosterFile');
    if (!input.files.length) return;
    const fd = new FormData();
    fd.append('file', input.files[0]);
    try {
        const res = await api('/api/posters/upload', { method: 'POST', body: fd });
        document.getElementById('caPosterUrl').value = res.posterUrl;
        document.getElementById('caPosterPreview').innerHTML = `<img src="${escapeHtml(res.posterUrl)}" />`;
        showToast('海报上传并通过魔数安全校验！', 'success');
    } catch (err) {
        input.value = '';
        showToast(err.message, 'error');
    }
}

async function submitCreateActivity(e) {
    e.preventDefault();
    const editId = document.getElementById('caEditId').value;
    const fenceType = document.getElementById('caFenceType').value;
    if (fenceType === 'POLYGON' && state.polygonVertices.length < 3) {
        showToast('多边形电子围栏至少需要在地图上点击 3 个顶点！', 'error');
        return;
    }
    const payload = {
        title: document.getElementById('caTitle').value,
        categoryId: Number(document.getElementById('caCategory').value),
        description: document.getElementById('caDesc').value,
        locationName: document.getElementById('caLocation').value,
        fenceType,
        fenceLat: Number(document.getElementById('caLat').value),
        fenceLng: Number(document.getElementById('caLng').value),
        fenceRadiusMeters: Number(document.getElementById('caRadius').value),
        fencePolygonJson: fenceType === 'POLYGON' ? JSON.stringify(state.polygonVertices) : null,
        regStartTime: document.getElementById('caRegStart').value + ':00',
        regEndTime: document.getElementById('caRegEnd').value + ':00',
        eventStartTime: document.getElementById('caEventStart').value + ':00',
        eventEndTime: document.getElementById('caEventEnd').value + ':00',
        maxCapacity: Number(document.getElementById('caCapacity').value),
        posterUrl: document.getElementById('caPosterUrl').value || null,
    };
    try {
        const res = await api(editId ? `/api/activities/${editId}` : '/api/activities', {
            method: editId ? 'PUT' : 'POST',
            body: JSON.stringify(payload),
        });
        closeModal('createActivityModal');
        showToast(res.message || '活动已提交审核！', 'success');
        loadOrganizerWorkspace();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function openCheckInPrompt(activityId) {
    const dynamicMode = confirm('是否开启【30秒滚动动态 TOTP 防截图签到码】？\n点“确定”= 30s 动态滚动码（防代签推荐）\n点“取消”= 静态限时签到码');
    const ttlStr = prompt('请输入本场签到总有效期（分钟，默认 30 分钟）：', '30');
    if (ttlStr === null) return;
    try {
        const res = await api(`/api/activities/${activityId}/checkin/open`, {
            method: 'POST',
            body: JSON.stringify({ ttlMinutes: Number(ttlStr) || 30, dynamicMode }),
        });
        showToast(`签到已开启！当前签到码：${res.data.checkinCode}`, 'success');
        loadOrganizerWorkspace();
        openLiveQrModal(activityId);
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function openLiveQrModal(activityId) {
    state.liveQrActivityId = activityId;
    document.getElementById('liveQrModal').classList.remove('hidden');
    await refreshLiveQr();
    clearInterval(state.liveQrTimer);
    state.liveQrTimer = setInterval(refreshLiveQr, 1000);
}

function closeLiveQrModal() {
    clearInterval(state.liveQrTimer);
    state.liveQrTimer = null;
    closeModal('liveQrModal');
}

async function refreshLiveQr() {
    if (!state.liveQrActivityId) return;
    try {
        const res = await api(`/api/activities/${state.liveQrActivityId}/checkin/live-code`);
        const d = res.data;
        document.getElementById('liveQrTitle').textContent = `现场签到大屏 - ${d.title}`;
        document.getElementById('liveQrModeBadge').textContent = d.dynamicMode
            ? `30 秒动态防截图 TOTP 模式（剩余 ${d.remainingSeconds}s 刷新）`
            : `静态限时签到码模式（截止 ${fmtTime(d.expiresAt)}）`;
        document.getElementById('liveQrCodeText').textContent = d.checkinCode;
        const pct = d.dynamicMode ? Math.round((d.remainingSeconds / d.stepSeconds) * 100) : 100;
        document.getElementById('liveQrBar').style.width = pct + '%';
        document.getElementById('liveQrHint').textContent = d.dynamicMode
            ? `QR 载荷：${d.qrPayload}`
            : `请现场同学在电子围栏内输入上方签到码`;
        drawDeterministicQrMatrix('liveQrCanvas', d.qrPayload);
    } catch {
        closeLiveQrModal();
    }
}

function drawDeterministicQrMatrix(canvasId, text) {
    const canvas = document.getElementById(canvasId);
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    const size = 21;
    const cell = Math.floor(canvas.width / (size + 2));
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, canvas.width, canvas.height);

    let hash = 2166136261;
    for (let i = 0; i < text.length; i++) {
        hash ^= text.charCodeAt(i);
        hash = Math.imul(hash, 16777619);
    }

    const drawFinder = (r0, c0) => {
        for (let r = 0; r < 7; r++) {
            for (let c = 0; c < 7; c++) {
                const border = r === 0 || r === 6 || c === 0 || c === 6;
                const inner = r >= 2 && r <= 4 && c >= 2 && c <= 4;
                ctx.fillStyle = (border || inner) ? '#0f172a' : '#ffffff';
                ctx.fillRect((c0 + c + 1) * cell, (r0 + r + 1) * cell, cell, cell);
            }
        }
    };
    drawFinder(0, 0);
    drawFinder(0, size - 7);
    drawFinder(size - 7, 0);

    for (let r = 0; r < size; r++) {
        for (let c = 0; c < size; c++) {
            const inFinder = (r < 8 && c < 8) || (r < 8 && c >= size - 8) || (r >= size - 8 && c < 8);
            if (inFinder) continue;
            hash = Math.imul(hash ^ (r * 31 + c * 17), 16777619);
            if ((hash & 1) === 1) {
                ctx.fillStyle = '#0f172a';
                ctx.fillRect((c + 1) * cell, (r + 1) * cell, cell, cell);
            }
        }
    }
}

async function closeCheckIn(activityId) {
    try {
        await api(`/api/activities/${activityId}/checkin/close`, { method: 'POST' });
        showToast('现场签到已关闭');
        loadOrganizerWorkspace();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function promptNotice(activityId) {
    const title = prompt('通知标题：');
    if (!title) return;
    const content = prompt('通知内容：');
    if (!content) return;
    try {
        await api(`/api/activities/${activityId}/notices`, {
            method: 'POST',
            body: JSON.stringify({ title, content }),
        });
        showToast('活动通知已发布给已报名学生！', 'success');
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function viewRoster(activityId, title) {
    try {
        const res = await api(`/api/activities/${activityId}/roster`);
        const rows = res.data || [];
        document.getElementById('detailModalTitle').textContent = `报名与签到名单 - ${title}`;
        document.getElementById('detailModalBody').innerHTML = `
            <div style="margin-bottom:10px;display:flex;justify-content:flex-end;">
                <button class="btn primary small" onclick="downloadCsv('/api/activities/${activityId}/roster/export', 'activity-${activityId}-roster.csv')">导出 Excel 兼容 CSV 名单</button>
            </div>
            ${rows.length ? `
            <table>
                <thead><tr><th>姓名</th><th>学号</th><th>学院</th><th>状态</th><th>签到</th><th>围栏距离</th><th>设备指纹</th></tr></thead>
                <tbody>
                    ${rows.map(r => `<tr>
                        <td>${escapeHtml(r.fullName)} (${escapeHtml(r.username)})</td>
                        <td>${escapeHtml(r.studentNo)}</td>
                        <td>${escapeHtml(r.department)}</td>
                        <td>${r.status === 'REGISTERED' ? '已报名' : '已取消'}</td>
                        <td>${r.checkedIn ? '已签到 ' + fmtTime(r.checkinTime) : '未签到'}</td>
                        <td>${r.checkinDistanceMeters != null ? r.checkinDistanceMeters + ' m' : '-'}</td>
                        <td><code>${escapeHtml(r.checkinDeviceId || '-')}</code></td>
                    </tr>`).join('')}
                </tbody>
            </table>` : '<div class="muted">暂无报名记录。</div>'}
        `;
        document.getElementById('detailModal').classList.remove('hidden');
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function viewStats(activityId) {
    try {
        const res = await api(`/api/activities/${activityId}/stats`);
        const s = res.data;
        document.getElementById('detailModalTitle').textContent = `活动数据统计 - ${s.title}`;
        document.getElementById('detailModalBody').innerHTML = `
            <div class="kpi-grid">
                <div class="kpi-card"><div class="kpi-label">报名人数 / 上限</div><div class="kpi-value">${s.registeredCount} / ${s.maxCapacity}</div></div>
                <div class="kpi-card"><div class="kpi-label">候补排队人数</div><div class="kpi-value">${s.waitlistCount || 0}</div></div>
                <div class="kpi-card"><div class="kpi-label">实际签到 / 到场率</div><div class="kpi-value">${s.checkedInCount} (${s.attendanceRate}%)</div></div>
                <div class="kpi-card"><div class="kpi-label">平均评分</div><div class="kpi-value">${s.averageRating} ★</div></div>
            </div>
            <h4>学生评价 (${s.reviewCount})</h4>
            ${(s.reviews || []).length ? s.reviews.map(r => `
                <div class="item-row">
                    <div><strong>${escapeHtml(r.studentName)}</strong> · ${'★'.repeat(r.rating)}<div class="muted">${escapeHtml(r.comment)}</div></div>
                    <span class="muted">${fmtTime(r.createdAt)}</span>
                </div>`).join('') : '<div class="muted">暂无学生评价</div>'}
        `;
        document.getElementById('detailModal').classList.remove('hidden');
    } catch (err) {
        showToast(err.message, 'error');
    }
}

// ==================== Admin Dashboard & Visual Charts ====================
function switchAdminSubtab(name, btn) {
    document.querySelectorAll('.subtab').forEach(b => b.classList.remove('active'));
    btn.classList.add('active');
    ['activities', 'users', 'categories', 'audit'].forEach(k => {
        document.getElementById('admin-sub-' + k).classList.toggle('hidden', k !== name);
    });
}

async function loadAdminDashboard() {
    try {
        const [statsRes, actRes, userRes, catRes, auditRes] = await Promise.all([
            api('/api/admin/stats'),
            api('/api/admin/activities'),
            api('/api/admin/users'),
            api('/api/admin/categories'),
            api('/api/admin/audit-logs'),
        ]);

        const st = statsRes.data;
        document.getElementById('adminStatsCards').innerHTML = `
            <div class="kpi-card"><div class="kpi-label">全校活动总数</div><div class="kpi-value">${st.totalActivities}</div></div>
            <div class="kpi-card"><div class="kpi-label">系统注册用户</div><div class="kpi-value">${st.totalUsers}</div></div>
            <div class="kpi-card"><div class="kpi-label">累计有效报名</div><div class="kpi-value">${st.totalRegistrations}</div></div>
            <div class="kpi-card"><div class="kpi-label">累计现场签到</div><div class="kpi-value">${st.totalCheckins}</div></div>
            <div class="kpi-card"><div class="kpi-label">全校平均到场率</div><div class="kpi-value">${st.overallAttendanceRate}%</div></div>
        `;

        drawCategoryDonutChart('chartCategoryDonut', st.activitiesByCategory || {});
        drawAttendanceBarChart('chartAttendanceBar', (st.activityBreakdown || []).slice(0, 6));
        drawAuditBarChart('chartAuditBar', st.auditByEvent || {});

        const acts = actRes.data || [];
        document.getElementById('admin-sub-activities').innerHTML = `
            <h3>活动审核与合规下架管理</h3>
            <table>
                <thead><tr><th>ID</th><th>活动名称</th><th>围栏</th><th>组织者</th><th>状态</th><th>报名/上限</th><th>操作</th></tr></thead>
                <tbody>
                    ${acts.map(a => `<tr>
                        <td>#${a.id}</td>
                        <td><strong>${escapeHtml(a.title)}</strong><div class="muted">${escapeHtml(a.locationName)}</div></td>
                        <td><span class="badge">${a.fenceType === 'POLYGON' ? '多边形' : '圆形'}</span></td>
                        <td>${escapeHtml(a.organizerName)}</td>
                        <td><span class="badge ${statusBadgeClass(a.status)}">${statusLabel(a.status)}</span></td>
                        <td>${a.registeredCount} / ${a.maxCapacity}</td>
                        <td class="btn-row">
                            ${a.status === 'PENDING_APPROVAL' ? `
                                <button class="btn success small" onclick="adminReviewActivity(${a.id}, 'APPROVED')">通过</button>
                                <button class="btn danger small" onclick="adminReviewActivity(${a.id}, 'REJECTED')">驳回</button>` : ''}
                            ${a.status === 'APPROVED' ? `<button class="btn danger-outline small" onclick="adminReviewActivity(${a.id}, 'TAKEDOWN')">违规下架</button>` : ''}
                            <button class="btn small" onclick="viewStats(${a.id})">统计</button>
                        </td>
                    </tr>`).join('')}
                </tbody>
            </table>
        `;

        const users = (userRes.data || []).filter(u => !u.username.startsWith('load'));
        document.getElementById('admin-sub-users').innerHTML = `
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">
                <h3 style="margin:0;">核心账号管理（已折叠 120 个 load01~load120 压测账号）</h3>
                <button class="btn primary small" onclick="adminCreateUserPrompt()">+ 新建组织者/学生账号</button>
            </div>
            <table>
                <thead><tr><th>用户名</th><th>姓名</th><th>学院</th><th>角色</th><th>状态</th><th>操作</th></tr></thead>
                <tbody>
                    ${users.map(u => `<tr>
                        <td>${escapeHtml(u.username)}</td>
                        <td>${escapeHtml(u.fullName)}</td>
                        <td>${escapeHtml(u.department || '-')}</td>
                        <td><span class="badge">${u.role}</span></td>
                        <td>${u.enabled ? '<span class="badge approved">正常</span>' : '<span class="badge rejected">禁用</span>'}</td>
                        <td class="btn-row">
                            <button class="btn small" onclick="adminToggleUser(${u.id}, ${!u.enabled})">${u.enabled ? '禁用' : '启用'}</button>
                            <button class="btn small" onclick="adminUnlockUser('${escapeHtml(u.username)}')">解锁登录</button>
                        </td>
                    </tr>`).join('')}
                </tbody>
            </table>
        `;

        const cats = catRes.data || [];
        document.getElementById('admin-sub-categories').innerHTML = `
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">
                <h3 style="margin:0;">活动分类管理</h3>
                <button class="btn primary small" onclick="adminCreateCategoryPrompt()">+ 新增分类</button>
            </div>
            <table>
                <thead><tr><th>ID</th><th>分类名称</th><th>说明</th><th>状态</th><th>操作</th></tr></thead>
                <tbody>
                    ${cats.map(c => `<tr>
                        <td>${c.id}</td>
                        <td><strong>${escapeHtml(c.name)}</strong></td>
                        <td>${escapeHtml(c.description || '')}</td>
                        <td>${c.enabled ? '<span class="badge approved">启用</span>' : '<span class="badge rejected">停用</span>'}</td>
                        <td><button class="btn small" onclick="adminToggleCategory(${c.id}, ${!c.enabled})">${c.enabled ? '停用' : '启用'}</button></td>
                    </tr>`).join('')}
                </tbody>
            </table>
        `;

        const logs = auditRes.data || [];
        document.getElementById('admin-sub-audit').innerHTML = `
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">
                <h3 style="margin:0;">安全与异常行为审计日志（最近 100 条）</h3>
                <button class="btn primary small" onclick="downloadCsv('/api/admin/audit-logs/export', 'security-audit-logs.csv')">导出安全审计 CSV</button>
            </div>
            <table>
                <thead><tr><th>时间</th><th>级别</th><th>事件类型</th><th>用户 / 角色</th><th>目标接口</th><th>详细信息</th></tr></thead>
                <tbody>
                    ${logs.map(l => `<tr>
                        <td>${fmtTime(l.createdAt)}</td>
                        <td class="severity-${l.severity}">${l.severity}</td>
                        <td><code>${escapeHtml(l.eventType)}</code></td>
                        <td>${escapeHtml(l.username)} (${escapeHtml(l.userRole)})</td>
                        <td><code>${escapeHtml(l.targetResource)}</code></td>
                        <td>${escapeHtml(l.detail)}</td>
                    </tr>`).join('')}
                </tbody>
            </table>
        `;
    } catch (err) {
        showToast(err.message, 'error');
    }
}

function drawCategoryDonutChart(canvasId, dataMap) {
    const canvas = document.getElementById(canvasId);
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    const w = canvas.width, h = canvas.height;
    ctx.clearRect(0, 0, w, h);
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, w, h);

    const entries = Object.entries(dataMap);
    const total = entries.reduce((s, [, v]) => s + v, 0);
    if (!total) {
        ctx.fillStyle = '#64748b'; ctx.fillText('暂无数据', 20, 40); return;
    }
    const colors = ['#2563eb', '#16a34a', '#d97706', '#7c3aed', '#dc2626', '#0891b2'];
    const cx = 92, cy = h / 2, r = 68, innerR = 36;
    let angle = -Math.PI / 2;
    entries.forEach(([label, val], idx) => {
        const slice = (val / total) * Math.PI * 2;
        ctx.beginPath();
        ctx.moveTo(cx, cy);
        ctx.arc(cx, cy, r, angle, angle + slice);
        ctx.closePath();
        ctx.fillStyle = colors[idx % colors.length];
        ctx.fill();
        angle += slice;

        // Legend
        const ly = 26 + idx * 24;
        ctx.fillStyle = colors[idx % colors.length];
        ctx.fillRect(184, ly - 10, 12, 12);
        ctx.fillStyle = '#1e293b';
        ctx.font = '12px sans-serif';
        ctx.fillText(`${label}: ${val} (${Math.round(val * 100 / total)}%)`, 202, ly);
    });
    ctx.beginPath();
    ctx.arc(cx, cy, innerR, 0, Math.PI * 2);
    ctx.fillStyle = '#ffffff';
    ctx.fill();
    ctx.fillStyle = '#0f172a';
    ctx.font = 'bold 16px sans-serif';
    ctx.textAlign = 'center';
    ctx.fillText(String(total), cx, cy + 5);
    ctx.textAlign = 'left';
}

function drawAttendanceBarChart(canvasId, items) {
    const canvas = document.getElementById(canvasId);
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    const w = canvas.width, h = canvas.height;
    ctx.clearRect(0, 0, w, h);
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, w, h);
    if (!items.length) return;

    const maxReg = Math.max(10, ...items.map(i => i.registeredCount));
    const left = 115, right = 22, barH = 16, gap = 14;
    ctx.font = '11px sans-serif';
    items.forEach((it, idx) => {
        const y = 18 + idx * (barH + gap);
        ctx.fillStyle = '#334155';
        const title = it.title.length > 9 ? it.title.slice(0, 9) + '…' : it.title;
        ctx.fillText(title, 6, y + 12);

        const maxW = w - left - right - 58;
        const regW = (it.registeredCount / maxReg) * maxW;
        const chkW = (it.checkedInCount / maxReg) * maxW;
        ctx.fillStyle = '#bfdbfe';
        ctx.fillRect(left, y, Math.max(2, regW), barH);
        ctx.fillStyle = '#2563eb';
        ctx.fillRect(left, y, Math.max(0, chkW), barH);
        ctx.fillStyle = '#1e293b';
        ctx.fillText(`${it.checkedInCount}/${it.registeredCount} (${it.attendanceRate}%)`, left + maxW + 6, y + 12);
    });
}

function drawAuditBarChart(canvasId, eventMap) {
    const canvas = document.getElementById(canvasId);
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    const w = canvas.width, h = canvas.height;
    ctx.clearRect(0, 0, w, h);
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, w, h);

    const entries = Object.entries(eventMap).sort((a, b) => b[1] - a[1]).slice(0, 6);
    if (!entries.length) {
        ctx.fillStyle = '#64748b'; ctx.font = '12px sans-serif'; ctx.fillText('暂无审计拦截事件', 20, 40); return;
    }
    const maxV = Math.max(1, ...entries.map(([, v]) => v));
    const left = 155, barH = 16, gap = 14;
    ctx.font = '11px sans-serif';
    entries.forEach(([ev, cnt], idx) => {
        const y = 18 + idx * (barH + gap);
        ctx.fillStyle = '#334155';
        ctx.fillText(ev.length > 20 ? ev.slice(0, 20) + '…' : ev, 6, y + 12);
        const bw = (cnt / maxV) * (w - left - 44);
        ctx.fillStyle = ev.includes('BLOCKED') || ev.includes('VIOLATION') || ev.includes('LIMIT') || ev.includes('REPLAY') || ev.includes('LOCK') || ev.includes('PROXY') || ev.includes('MALICIOUS')
            ? '#ef4444' : '#3b82f6';
        ctx.fillRect(left, y, Math.max(4, bw), barH);
        ctx.fillStyle = '#0f172a';
        ctx.fillText(String(cnt), left + bw + 6, y + 12);
    });
}

async function adminReviewActivity(id, status) {
    const remark = prompt(`请输入操作备注（状态变更 -> ${status}）：`, status === 'APPROVED' ? '审核通过' : '不符合规范');
    if (remark === null) return;
    try {
        await api(`/api/admin/activities/${id}/status`, {
            method: 'POST',
            body: JSON.stringify({ status, remark }),
        });
        showToast('活动审核状态已更新', 'success');
        loadAdminDashboard();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function adminToggleUser(id, enabled) {
    try {
        await api(`/api/admin/users/${id}`, {
            method: 'PUT',
            body: JSON.stringify({ enabled }),
        });
        showToast('账号状态已更新', 'success');
        loadAdminDashboard();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function adminUnlockUser(username) {
    try {
        const res = await api(`/api/admin/users/${encodeURIComponent(username)}/unlock`, { method: 'POST' });
        showToast(res.message, 'success');
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function adminCreateUserPrompt() {
    const username = prompt('用户名（至少3位）：');
    if (!username) return;
    const password = prompt('初始密码（至少6位）：', '123456');
    if (!password) return;
    const fullName = prompt('姓名/组织名：');
    if (!fullName) return;
    const role = (prompt('角色（STUDENT / ORGANIZER / ADMIN）：', 'ORGANIZER') || 'ORGANIZER').toUpperCase();
    try {
        await api('/api/admin/users', {
            method: 'POST',
            body: JSON.stringify({ username, password, fullName, role, department: '校内单位' }),
        });
        showToast('新账号创建成功', 'success');
        loadAdminDashboard();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function adminCreateCategoryPrompt() {
    const name = prompt('新分类名称：');
    if (!name) return;
    const description = prompt('分类描述：', '');
    try {
        await api('/api/admin/categories', {
            method: 'POST',
            body: JSON.stringify({ name, description }),
        });
        showToast('分类已创建', 'success');
        await loadCategories();
        loadAdminDashboard();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

async function adminToggleCategory(id, enabled) {
    try {
        await api(`/api/admin/categories/${id}`, {
            method: 'PUT',
            body: JSON.stringify({ enabled }),
        });
        await loadCategories();
        loadAdminDashboard();
    } catch (err) {
        showToast(err.message, 'error');
    }
}

// ==================== Live 3-Tier Verification Lab ====================
async function runLiveConcurrencyLab() {
    const btn = document.getElementById('btnRunLabConcurrency');
    const out = document.getElementById('labConcurrencyResult');
    const chartWrap = document.getElementById('labChartWrap');
    const capacity = Number(document.getElementById('labCapacity').value) || 10;
    const concurrency = Number(document.getElementById('labConcurrency').value) || 80;
    btn.disabled = true;
    btn.textContent = '三级并发压测执行中...';
    out.innerHTML = '<div class="muted">正在启动真实并发线程池对 V1（无锁）→ V2（DB原子更新）→ V3（内存原子预扣）进行三级对照压测...</div>';
    try {
        const res = await api('/api/lab/run-concurrency-demo', {
            method: 'POST',
            body: JSON.stringify({ capacity, concurrency }),
        });
        const v1 = res.v1Unsafe;
        const v2 = res.v2Safe;
        const v3 = res.v3Fast;
        out.innerHTML = `
            <div class="lab-compare">
                <div class="lab-box fail">
                    <h4 style="margin-top:0;color:#b91c1c;">V1 无锁基线（验证失败）</h4>
                    <div>落库报名：<strong style="font-size:20px;color:#b91c1c;">${v1.actualDbRegistered}</strong> / ${v1.expectedMaxCapacity}</div>
                    <div>超卖人数：<strong style="color:#b91c1c;">+${v1.oversoldCount} 人</strong></div>
                    <div>吞吐 QPS：${v1.qps} req/s</div>
                    <div>平均/P95 延迟：${v1.avgLatencyMs} / ${v1.p95LatencyMs} ms</div>
                </div>
                <div class="lab-box pass">
                    <h4 style="margin-top:0;color:#15803d;">V2 DB 原子更新（零超卖）</h4>
                    <div>落库报名：<strong style="font-size:20px;color:#15803d;">${v2.actualDbRegistered}</strong> / ${v2.expectedMaxCapacity}</div>
                    <div>超卖人数：<strong style="color:#15803d;">0 人</strong>（拦截 ${v2.rejectedResponses}）</div>
                    <div>吞吐 QPS：<strong>${v2.qps} req/s</strong></div>
                    <div>平均/P95 延迟：${v2.avgLatencyMs} / ${v2.p95LatencyMs} ms</div>
                </div>
                <div class="lab-box fast">
                    <h4 style="margin-top:0;color:#1d4ed8;">V3 内存原子预扣+DB落库（最优）</h4>
                    <div>落库报名：<strong style="font-size:20px;color:#1d4ed8;">${v3.actualDbRegistered}</strong> / ${v3.expectedMaxCapacity}</div>
                    <div>超卖人数：<strong style="color:#1d4ed8;">0 人</strong>（微秒级拦截 ${v3.rejectedResponses}）</div>
                    <div>吞吐 QPS：<strong style="font-size:18px;color:#1d4ed8;">${v3.qps} req/s</strong></div>
                    <div>平均/P95 延迟：<strong>${v3.avgLatencyMs} / ${v3.p95LatencyMs} ms</strong></div>
                </div>
            </div>
        `;
        chartWrap.classList.remove('hidden');
        drawLabPerfChart('labPerfChart', v1, v2, v3);
        showToast('三级并发对照实验完成，结果已写入审计日志！', 'success');
    } catch (err) {
        out.innerHTML = `<div class="muted" style="color:#b91c1c;">${escapeHtml(err.message)}</div>`;
    } finally {
        btn.disabled = false;
        btn.textContent = '运行三级实机对照实验';
    }
}

function drawLabPerfChart(canvasId, v1, v2, v3) {
    const canvas = document.getElementById(canvasId);
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    const w = canvas.width, h = canvas.height;
    ctx.clearRect(0, 0, w, h);
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, w, h);

    // Left half: QPS comparison, Right half: P95 Latency comparison
    const tiers = [
        { name: 'V1 无锁', qps: v1.qps, p95: v1.p95LatencyMs, color: '#ef4444' },
        { name: 'V2 DB原子', qps: v2.qps, p95: v2.p95LatencyMs, color: '#16a34a' },
        { name: 'V3 预扣优化', qps: v3.qps, p95: v3.p95LatencyMs, color: '#2563eb' },
    ];
    const maxQps = Math.max(10, ...tiers.map(t => t.qps));
    const maxP95 = Math.max(5, ...tiers.map(t => t.p95));

    ctx.fillStyle = '#0f172a';
    ctx.font = 'bold 13px sans-serif';
    ctx.fillText('吞吐量对比 (QPS，越高越好)', 30, 24);
    ctx.fillText('P95 响应延迟对比 (ms，越低越好)', 470, 24);

    tiers.forEach((t, i) => {
        const y = 50 + i * 52;
        ctx.font = '12px sans-serif';
        ctx.fillStyle = '#334155';
        ctx.fillText(t.name, 30, y + 18);
        const qw = (t.qps / maxQps) * 240;
        ctx.fillStyle = t.color;
        ctx.fillRect(110, y, Math.max(4, qw), 26);
        ctx.fillStyle = '#0f172a';
        ctx.fillText(`${t.qps} req/s`, 118 + qw, y + 18);

        ctx.fillStyle = '#334155';
        ctx.fillText(t.name, 470, y + 18);
        const pw = (t.p95 / maxP95) * 240;
        ctx.fillStyle = t.color;
        ctx.fillRect(550, y, Math.max(4, pw), 26);
        ctx.fillStyle = '#0f172a';
        ctx.fillText(`${t.p95} ms`, 558 + pw, y + 18);
    });
}

// ==================== Interactive Campus Geofence Canvas ====================
function haversineMeters(lat1, lng1, lat2, lng2) {
    const R = 6371000;
    const toRad = d => d * Math.PI / 180;
    const dLat = toRad(lat2 - lat1);
    const dLng = toRad(lng2 - lng1);
    const a = Math.sin(dLat / 2) ** 2 + Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLng / 2) ** 2;
    return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

function isPointInPolygon(lat, lng, poly) {
    let inside = false;
    for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
        const yi = poly[i].lat, xi = poly[i].lng;
        const yj = poly[j].lat, xj = poly[j].lng;
        const intersect = ((yi > lat) !== (yj > lat)) && (lng < (xj - xi) * (lat - yi) / (yj - yi) + xi);
        if (intersect) inside = !inside;
    }
    return inside;
}

function latLngToXY(lat, lng, w, h) {
    const x = ((lng - MAP_BOUNDS.minLng) / (MAP_BOUNDS.maxLng - MAP_BOUNDS.minLng)) * w;
    const y = (1 - (lat - MAP_BOUNDS.minLat) / (MAP_BOUNDS.maxLat - MAP_BOUNDS.minLat)) * h;
    return { x, y };
}

function xyToLatLng(x, y, w, h) {
    const lng = MAP_BOUNDS.minLng + (x / w) * (MAP_BOUNDS.maxLng - MAP_BOUNDS.minLng);
    const lat = MAP_BOUNDS.minLat + (1 - y / h) * (MAP_BOUNDS.maxLat - MAP_BOUNDS.minLat);
    return { lat, lng };
}

function metersToPixels(meters, w) {
    const totalWidthMeters = haversineMeters(31.2304, MAP_BOUNDS.minLng, 31.2304, MAP_BOUNDS.maxLng);
    return (meters / totalWidthMeters) * w;
}

function drawBaseCampusMap(ctx, w, h) {
    ctx.clearRect(0, 0, w, h);
    ctx.fillStyle = '#eff6ff';
    ctx.fillRect(0, 0, w, h);

    ctx.strokeStyle = '#dbeafe';
    ctx.lineWidth = 1;
    for (let i = 1; i < 8; i++) {
        ctx.beginPath(); ctx.moveTo((w / 8) * i, 0); ctx.lineTo((w / 8) * i, h); ctx.stroke();
    }
    for (let j = 1; j < 4; j++) {
        ctx.beginPath(); ctx.moveTo(0, (h / 4) * j); ctx.lineTo(w, (h / 4) * j); ctx.stroke();
    }

    ctx.font = '11px sans-serif';
    LANDMARKS.forEach(lm => {
        const pt = latLngToXY(lm.lat, lm.lng, w, h);
        ctx.fillStyle = '#64748b';
        ctx.fillRect(pt.x - 4, pt.y - 4, 8, 8);
        ctx.fillStyle = '#334155';
        ctx.fillText(lm.name, pt.x + 7, pt.y + 4);
    });
}

function redrawCreateFenceMap() {
    const canvas = document.getElementById('createFenceCanvas');
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    const w = canvas.width, h = canvas.height;
    drawBaseCampusMap(ctx, w, h);

    const mode = document.getElementById('caFenceType').value;
    if (mode === 'POLYGON') {
        const pts = state.polygonVertices;
        if (pts.length > 0) {
            ctx.beginPath();
            pts.forEach((p, idx) => {
                const xy = latLngToXY(p.lat, p.lng, w, h);
                if (idx === 0) ctx.moveTo(xy.x, xy.y);
                else ctx.lineTo(xy.x, xy.y);
            });
            if (pts.length >= 3) ctx.closePath();
            ctx.fillStyle = 'rgba(124, 58, 237, 0.18)';
            if (pts.length >= 3) ctx.fill();
            ctx.strokeStyle = '#7c3aed';
            ctx.lineWidth = 2;
            ctx.stroke();

            pts.forEach((p, idx) => {
                const xy = latLngToXY(p.lat, p.lng, w, h);
                ctx.beginPath();
                ctx.arc(xy.x, xy.y, 5, 0, Math.PI * 2);
                ctx.fillStyle = '#6d28d9';
                ctx.fill();
                ctx.fillStyle = '#fff';
                ctx.font = 'bold 9px sans-serif';
                ctx.fillText(String(idx + 1), xy.x - 2.5, xy.y + 3);
            });
        }
        return;
    }

    const lat = Number(document.getElementById('caLat').value) || 31.2304;
    const lng = Number(document.getElementById('caLng').value) || 121.4737;
    const radius = Number(document.getElementById('caRadius').value) || 100;
    const pt = latLngToXY(lat, lng, w, h);
    const rPx = metersToPixels(radius, w);

    ctx.beginPath();
    ctx.arc(pt.x, pt.y, rPx, 0, Math.PI * 2);
    ctx.fillStyle = 'rgba(37, 99, 235, 0.18)';
    ctx.fill();
    ctx.strokeStyle = '#2563eb';
    ctx.lineWidth = 2;
    ctx.stroke();

    ctx.beginPath();
    ctx.arc(pt.x, pt.y, 5, 0, Math.PI * 2);
    ctx.fillStyle = '#1d4ed8';
    ctx.fill();
}

function redrawCheckinFenceMap() {
    const canvas = document.getElementById('checkinFenceCanvas');
    if (!canvas || !state.checkinTarget) return;
    const ctx = canvas.getContext('2d');
    const w = canvas.width, h = canvas.height;
    drawBaseCampusMap(ctx, w, h);

    const { fenceType, fenceLat, fenceLng, fenceRadius, polygon } = state.checkinTarget;
    const center = latLngToXY(fenceLat, fenceLng, w, h);

    if (fenceType === 'POLYGON' && polygon && polygon.length >= 3) {
        ctx.beginPath();
        polygon.forEach((p, idx) => {
            const xy = latLngToXY(p.lat, p.lng, w, h);
            if (idx === 0) ctx.moveTo(xy.x, xy.y);
            else ctx.lineTo(xy.x, xy.y);
        });
        ctx.closePath();
        ctx.fillStyle = 'rgba(22, 163, 74, 0.2)';
        ctx.fill();
        ctx.strokeStyle = '#16a34a';
        ctx.lineWidth = 2;
        ctx.stroke();
    } else {
        const rPx = metersToPixels(fenceRadius, w);
        ctx.beginPath();
        ctx.arc(center.x, center.y, rPx, 0, Math.PI * 2);
        ctx.fillStyle = 'rgba(22, 163, 74, 0.18)';
        ctx.fill();
        ctx.strokeStyle = '#16a34a';
        ctx.lineWidth = 2;
        ctx.stroke();
    }

    const uLat = Number(document.getElementById('ciLat').value);
    const uLng = Number(document.getElementById('ciLng').value);
    if (!Number.isNaN(uLat) && !Number.isNaN(uLng)) {
        const uPt = latLngToXY(uLat, uLng, w, h);
        const dist = haversineMeters(uLat, uLng, fenceLat, fenceLng);
        const inside = (fenceType === 'POLYGON' && polygon && polygon.length >= 3)
            ? isPointInPolygon(uLat, uLng, polygon)
            : dist <= fenceRadius;

        ctx.beginPath();
        ctx.moveTo(center.x, center.y);
        ctx.lineTo(uPt.x, uPt.y);
        ctx.strokeStyle = inside ? '#16a34a' : '#dc2626';
        ctx.setLineDash([4, 4]);
        ctx.stroke();
        ctx.setLineDash([]);

        ctx.beginPath();
        ctx.arc(uPt.x, uPt.y, 6, 0, Math.PI * 2);
        ctx.fillStyle = inside ? '#16a34a' : '#dc2626';
        ctx.fill();

        const preview = document.getElementById('ciDistancePreview');
        preview.className = `distance-preview ${inside ? 'ok' : 'bad'}`;
        preview.textContent = fenceType === 'POLYGON'
            ? (inside ? `多边形射线法预估：位于划定区域内（距中心 ${dist.toFixed(1)} 米），提交后由后端二次强校验`
                      : `多边形射线法预估：已超出多边形围栏（距中心 ${dist.toFixed(1)} 米），后端将强制拦截！`)
            : (inside ? `圆形围栏预估：${dist.toFixed(1)} 米 ≤ ${fenceRadius} 米（位于围栏内，提交后由后端二次校验）`
                      : `圆形围栏预估：${dist.toFixed(1)} 米 > ${fenceRadius} 米（已超出围栏，后端将强制拦截！）`);
    }
}

function bindCanvasEvents() {
    const createCanvas = document.getElementById('createFenceCanvas');
    createCanvas.addEventListener('click', (e) => {
        const rect = createCanvas.getBoundingClientRect();
        const x = (e.clientX - rect.left) * (createCanvas.width / rect.width);
        const y = (e.clientY - rect.top) * (createCanvas.height / rect.height);
        const { lat, lng } = xyToLatLng(x, y, createCanvas.width, createCanvas.height);
        const mode = document.getElementById('caFenceType').value;
        if (mode === 'POLYGON') {
            state.polygonVertices.push({ lat: Number(lat.toFixed(6)), lng: Number(lng.toFixed(6)) });
            updatePolyInfo();
        } else {
            document.getElementById('caLat').value = lat.toFixed(6);
            document.getElementById('caLng').value = lng.toFixed(6);
        }
        redrawCreateFenceMap();
    });

    const checkinCanvas = document.getElementById('checkinFenceCanvas');
    checkinCanvas.addEventListener('click', (e) => {
        const rect = checkinCanvas.getBoundingClientRect();
        const x = (e.clientX - rect.left) * (checkinCanvas.width / rect.width);
        const y = (e.clientY - rect.top) * (checkinCanvas.height / rect.height);
        const { lat, lng } = xyToLatLng(x, y, checkinCanvas.width, checkinCanvas.height);
        document.getElementById('ciLat').value = lat.toFixed(6);
        document.getElementById('ciLng').value = lng.toFixed(6);
        redrawCheckinFenceMap();
    });
}

function statusBadgeClass(s) {
    return { APPROVED: 'approved', PENDING_APPROVAL: 'pending', REJECTED: 'rejected', TAKEDOWN: 'takedown' }[s] || '';
}

function statusLabel(s) {
    return { APPROVED: '已通过', PENDING_APPROVAL: '待审核', REJECTED: '已驳回', TAKEDOWN: '已下架' }[s] || s;
}
