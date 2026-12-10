const { app, BrowserWindow, shell, Menu } = require('electron');

// Trang ứng dụng Quản lý công trình (artifact trên claude.ai)
const APP_URL = 'https://claude.ai/code/artifact/17895f92-f5aa-417f-863a-35ccecca9fec';

// Chỉ một cửa sổ chạy cùng lúc
if (!app.requestSingleInstanceLock()) {
  app.quit();
}

// Các trang đăng nhập Google bị chặn trong cửa sổ nhúng: mở bằng trình duyệt ngoài
function isExternal(url) {
  try {
    const host = new URL(url).hostname;
    return !(host === 'claude.ai' || host.endsWith('.claude.ai'));
  } catch (e) {
    return false;
  }
}

let win;

function createWindow() {
  Menu.setApplicationMenu(null);
  win = new BrowserWindow({
    width: 1280,
    height: 860,
    minWidth: 900,
    minHeight: 600,
    title: 'Nhật ký giám sát',
    autoHideMenuBar: true,
    webPreferences: {
      // Lưu đăng nhập lâu dài để không phải đăng nhập lại mỗi lần mở
      partition: 'persist:nkgs',
      contextIsolation: true,
      nodeIntegration: false,
    },
  });

  win.webContents.setWindowOpenHandler(({ url }) => {
    shell.openExternal(url);
    return { action: 'deny' };
  });

  win.webContents.on('will-navigate', (event, url) => {
    if (isExternal(url)) {
      event.preventDefault();
      shell.openExternal(url);
    }
  });

  win.loadURL(APP_URL);
}

app.on('second-instance', () => {
  if (win) {
    if (win.isMinimized()) win.restore();
    win.focus();
  }
});

app.whenReady().then(createWindow);

app.on('window-all-closed', () => app.quit());
