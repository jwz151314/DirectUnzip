package cn.directunzip.mobile;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, packageName="cn.directunzip.publicapp",qualifiers="zh-rCN-w360dp-h740dp")
public class PublicUiTest {
    MainActivity app;
    ActivityController<MainActivity> ctl;
    SharedPreferences prefs;
    private static final String AUTH="test.documents";
    private File root;
    private static Uri tree(String id) {return DocumentsContract.buildTreeDocumentUri(AUTH,id);}
    private static Uri doc(String id) {return DocumentsContract.buildDocumentUri(AUTH,id);}
    private File file(String name) {return new File(root,name);}
    private void pick(int code,Uri uri) {app.onActivityResult(code,Activity.RESULT_OK,new Intent().setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION));}
    private void idle() throws Exception {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        CountDownLatch done=new CountDownLatch(1);
        app.background(done::countDown);
        assertTrue(done.await(20,TimeUnit.SECONDS));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
    TextView status() throws Exception {
        java.lang.reflect.Field f=MainActivity.class.getDeclaredField("status");
        f.setAccessible(true);
        return (TextView)f.get(app);
    }
    @Before public void before() {
        ctl=Robolectric.buildActivity(MainActivity.class).setup();
        app=ctl.get();
        prefs=app.getSharedPreferences("direct-unzip",0);
        prefs.edit().putBoolean("notificationAsked",true).apply();
        root=new File(app.getFilesDir(),"sandbox");
        root.mkdirs();
        Docs provider=new Docs();
        provider.root=root;
        android.content.pm.ProviderInfo info=new android.content.pm.ProviderInfo();
        info.authority=AUTH;
        provider.attachInfo(app,info);
        ShadowContentResolver.registerProviderInternal(AUTH,provider);
    }
    @After public void close() {
        if (ctl!=null) ctl.pause().stop().destroy();
    }
    static TextView search(View v,String text) {
        if (v instanceof TextView && ((TextView)v).getText().toString().equals(text)) return (TextView)v;
        if (v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++) {
                TextView hit=search(g.getChildAt(i),text);
                if(hit!=null)return hit;
            }
        }
        return null;
    }
    TextView find(String text) {
        TextView hit=search(app.getWindow().getDecorView(),text);
        assertNotNull(text,hit);
        return hit;
    }
    private void measurePage(int width) {
        View root=app.getWindow().getDecorView();
        root.measure(View.MeasureSpec.makeMeasureSpec(app.dp(width),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(app.dp(560),View.MeasureSpec.EXACTLY));
        root.layout(0,0,root.getMeasuredWidth(),root.getMeasuredHeight());
    }

    @Test @Config(qualifiers="zh-rCN-w320dp-h560dp")
    public void nightHeaderAndShortcutsStayReadable() {
        measurePage(320);
        assertTrue(find("开始解压").getParent() instanceof NightHeader);
        TextView homeButton=find("更换图片");
        assertEquals("更换首页图片",homeButton.getContentDescription());
        assertTrue(homeButton.isShown() && homeButton.getHeight()>=app.dp(48));
        assertEquals(1,homeButton.getLineCount());
        assertTrue(app.getResources().getIdentifier("night","drawable",app.getPackageName())!=0);
        for(String text:new String[]{"首页","游戏库","视频封装","任务中心","设置"}) {
            TextView shortcut=find(text);
            assertSame(find("游戏库").getParent(),shortcut.getParent());
            assertNotNull(shortcut.getCompoundDrawablesRelative()[1]);
            assertTrue(shortcut.getHeight()>=app.dp(48));
            assertEquals(0,shortcut.getLayout().getEllipsisCount(shortcut.getLineCount()-1));
        }
        assertFalse(find("选择文件后可预览包内内容").isShown());
        app.code.setText("kept");
        find("浅色模式").performClick();
        measurePage(320);
        assertEquals("kept",app.code.getText().toString());
        assertTrue(find("深色模式").isShown());
        find("游戏库").performClick();
        measurePage(320);
        TextView libraryButton=search((View)find("游戏资源库").getParent(),"更换图片");
        assertEquals("更换游戏库图片",libraryButton.getContentDescription());
        assertTrue(libraryButton.isShown() && libraryButton.getHeight()>=app.dp(48));
        assertEquals(1,libraryButton.getLineCount());
        assertTrue(find("返回解压").isShown());
        find("返回解压").performClick();
        assertEquals("kept",app.code.getText().toString());
    }

    @Test public void libraryShowsGamesBeforeSettingsAndNavigatesInPlace() throws Exception {
        launcher("com.siglus.first","星河");
        find("游戏库").performClick();
        find("扫描已安装游戏").performClick();idle();
        measurePage(360);
        int[] game=new int[2],settings=new int[2];
        find("星河").getLocationOnScreen(game);
        find("扫描已安装游戏").getLocationOnScreen(settings);
        assertTrue(game[1]<settings[1]);
        assertTrue(find("添加与设置").performClick());
        assertTrue(find("回到我的游戏").performClick());
        View header=(View)find("返回解压").getParent();
        assertTrue(header instanceof NightHeader);
        assertTrue(search(header,"游戏资源库").isShown());
        assertFalse(find("打开压缩包").isShown());
    }

    @Test public void nightToolButtonsAndChecksUseTheSameTheme() {
        assertTrue(find("浅色模式").isShown());
        measurePage(360);
        for(String label:new String[]{"高级设置","整理与历史","完整性检测","本地密码本"}) {
            Button button=(Button)find(label);
            android.graphics.drawable.RippleDrawable background=
                    (android.graphics.drawable.RippleDrawable)button.getBackground();
            android.graphics.drawable.GradientDrawable mask=(android.graphics.drawable.GradientDrawable)
                    background.findDrawableByLayerId(android.R.id.mask);
            assertTrue(label,mask.getCornerRadius()>0);
            boolean enabled=button.isEnabled();
            for(int state=0;state<3;state++) {
                button.setEnabled(state!=2);
                button.setPressed(state==1);
                android.graphics.drawable.GradientDrawable surface=(android.graphics.drawable.GradientDrawable)
                        background.getDrawable(0).getCurrent();
                assertEquals(label,mask.getCornerRadius(),surface.getCornerRadius(),0.01f);
                assertNotEquals(label,android.graphics.Color.WHITE,surface.getColor().getDefaultColor());
            }
            button.setEnabled(enabled);
        }
        for(String label:new String[]{"显示","自动解压内层包"}) {
            CheckBox check=(CheckBox)find(label);
            assertEquals(label,app.MUTED,check.getButtonTintList().getDefaultColor());
            check.setEnabled(false);
            assertEquals(label,app.MUTED,check.getCurrentTextColor());
        }
    }
    @Test public void rapidNavigationKeepsHomeUsable() throws Exception {
        app.code.setText("retained");
        for(int i=0;i<3;i++) {
            find("游戏库").performClick();
            assertTrue(find("游戏库").isSelected());
            find("首页").performClick();
        }
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(450,TimeUnit.MILLISECONDS);
        View home=(View)field("home");
        assertTrue(home.isShown());
        assertTrue(find("首页").isSelected());
        assertFalse(find("游戏库").isSelected());
        assertEquals(0f,home.getTranslationY(),.01f);
        assertEquals(1f,home.getAlpha(),.01f);
        assertEquals("retained",app.code.getText().toString());
        find("视频封装").performClick();
        ((EditText)field("packCode")).setText("fixture");
        assertTrue(((Button)field("pack")).isSelected());
        assertNull(ShadowAlertDialog.getLatestAlertDialog());
        find("分别生成视频").performClick();
        find("任务中心").performClick();
        assertFalse(find("视频封装").isSelected());
        idle();
        assertNull(field("movieArt"));
        assertEquals("",((EditText)field("packCode")).getText().toString());
        find("视频封装").performClick();
        assertTrue(((CheckBox)find("分别生成视频")).isChecked());
        app.onBackPressed();
        assertTrue(find("首页").isSelected());
        assertTrue(find("首页").isShown());
    }

    @Test public void home() throws Exception {
        assertEquals("cn.directunzip.publicapp",app.getPackageName());
        app.code.setText("kept");
        assertTrue(find("游戏库").performClick());
        find("添加游戏文件夹");
        assertFalse(find("打开压缩包").isShown());
        find("返回解压").performClick();
        assertTrue(find("打开压缩包").isShown());
        assertEquals("kept",app.code.getText().toString());
        assertTrue(find("设置").performClick());
        for(String name:new String[]{"主题颜色","选择背景图片","清除背景","应用内悬浮进度","清理临时文件和断点",
                "自动识别存档","备份存档","恢复存档到新目录","恢复可读文件 · ZIP / MP4","背景与每日换图"})
            assertTrue(name,find(name).isShown());
        assertTrue(find("视频封装").performClick());
        assertTrue(((Button)field("pack")).isSelected());
        assertTrue(((CheckBox)find("完成后自动校验")).isChecked());
        assertFalse(((CheckBox)find("断点续传（关闭更快，中断后需重来）")).isChecked());
        assertTrue(find("估算大小与时间").isShown());
        assertTrue(find("选择保存位置").isShown());
        app.onBackPressed();
    }
    @Test public void sceneOptInAndSourceIsolation() throws Exception {
        assertEquals("",prefs.getString("dailyScene",""));
        assertEquals(-1,SceneGallery.index("",0,20400));
        assertEquals(-1,SceneGallery.index("unknown",0,20400));
        for(String mode:new String[]{"art","photo"}) {
            Set<Integer> seen=new HashSet<>();
            for(int slot=0;slot<7;slot++){
                int index=SceneGallery.index(mode,slot,20400);
                assertEquals("art".equals(mode),index<10);
                assertNotEquals(index,SceneGallery.index(mode,slot,20401));
                assertTrue(seen.add(index));
                try(java.io.InputStream stream=app.getAssets().open("scene"+slot+".jpg")) {
                    assertEquals(255,stream.read());
                    assertEquals(216,stream.read());
                }
            }
        }
        find("设置").performClick();
        find("每日手绘 · 彩 雅介").performClick();idle();
        assertTrue(Shadows.shadowOf(dialog()).getMessage().toString().contains("gakaisozai.up.seesaa.net"));
        dialog().getButton(-2).performClick();
        assertEquals("",prefs.getString("dailyScene",""));
    }

    static class Docs extends ContentProvider {
        File root;
        @Override public boolean onCreate(){return true;}
        private File local(Uri u) {
            String id=DocumentsContract.getDocumentId(u);
            if(id.contains("..")||id.startsWith("/")||id.contains(":")) throw new IllegalArgumentException(id);
            return new File(root,id);
        }
        @Override public android.database.Cursor query(Uri u, String[] columns,String s,String[] a,String sort) {
            android.database.MatrixCursor out=new android.database.MatrixCursor(columns);
            File item=local(u);
            File[] files="children".equals(u.getLastPathSegment()) ? item.listFiles():new File[]{item};
            if(files==null) return null;
            for(File f:files){
                android.database.MatrixCursor.RowBuilder row=out.newRow();
                for(String c:columns) {
                    if(c.equals("document_id")) row.add(root.toPath().relativize(f.toPath()).toString().replace('\\','/'));
                    else if(c.equals("_display_name")) row.add(f.getName());
                    else if(c.equals("_size")) row.add(f.length());
                    else if(c.equals("last_modified")) row.add(f.lastModified());
                    else if(c.equals("mime_type")) row.add(f.isDirectory()?"vnd.android.document/directory":"application/octet-stream");
                    else row.add(null);
                }
            }
            return out;
        }
        @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
            return ParcelFileDescriptor.open(local(uri), ParcelFileDescriptor.parseMode(mode));
        }
        @Override public Bundle call(String method,String arg,Bundle data) {
            Uri u=data.getParcelable("uri");
            File f=local(u);
            Bundle result=new Bundle();
            String name=data.getString("_display_name");
            try {
                if(method.equals("android:createDocument")){
                    f=new File(f,name);
                    if("vnd.android.document/directory".equals(data.getString("mime_type")))assertTrue(f.mkdir());
                    else assertTrue(f.createNewFile());
                } else if (method.equals("android:renameDocument")){
                    File out=new File(f.getParentFile(),name);
                    assertTrue(f.renameTo(out));
                    f=out;
                } else if(method.equals("android:deleteDocument")) {assertTrue(f.delete());return result;}
                else throw new AssertionError(method);
                result.putParcelable("uri",DocumentsContract.buildDocumentUriUsingTree(u,
                        root.toPath().relativize(f.toPath()).toString().replace('\\','/')));
                return result;
            } catch(IOException e) {throw new IllegalStateException(e);}
        }
        @Override public String getType(Uri uri){return "application/octet-stream";}
        @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
        @Override public int delete(Uri uri,String s,String[] args){throw new UnsupportedOperationException();}
        @Override public int update(Uri uri,ContentValues v,String s,String[] args){throw new UnsupportedOperationException();}
    }
    @Test public void createZipAndRestoreVersion() throws Exception {
        file("game/save").mkdirs();
        file("out").mkdir();
        File slot=file("game/save/slot.sav");
        java.nio.file.Files.write(slot.toPath(),new byte[]{42});
        String zip=OrdinaryArchive.create(app,tree("game"),true,tree("out"),false,()->{},n->{});
        try(java.util.zip.ZipFile archive=new java.util.zip.ZipFile(file("out/"+zip))) {
            assertEquals(42,archive.getInputStream(archive.getEntry("game/save/slot.sav")).read());
        }
        assertEquals("game (2).zip",OrdinaryArchive.create(app,tree("game"),true,tree("out"),false,()->{},n->{}));
        assertTrue(file("out/game.zip").isFile());
        SaveSearch.Folder save=new SaveSearch.Folder("game/save","save","save",1);
        save.parent=new SaveSearch.Folder("game","game","game",0);
        List<VideoEngine.SourceEntry> entries=AndroidFiles.saveSources(app,tree("game"),tree("out"),()->{},save);
        SaveBackup.copy(app,tree("out"),entries,false,()->{},n->{},prefs,tree("game"),save);
        String[] row=SaveBackup.versions(prefs,tree("game")).get(0);
        assertEquals("save",row[4]);
        java.nio.file.Files.write(slot.toPath(),new byte[]{11});
        SaveBackup.rollback(app,prefs,row,()->{},n->{});
        assertEquals(42,java.nio.file.Files.readAllBytes(slot.toPath())[0]);
        assertEquals(2,SaveBackup.versions(prefs,null).size());
        SaveBackup.rollback(app,prefs,SaveBackup.versions(prefs,null).get(0),()->{},n->{});
        assertEquals(11,java.nio.file.Files.readAllBytes(slot.toPath())[0]);
    }

    @Test public void autoImportProfileAndLazyLibrary() throws Exception {
        AndroidShelf shelf=new AndroidShelf(app,prefs);
        ArchiveEngine.Package archive=new ArchiveEngine.Package();
        ArchiveEngine.Entry entry=new ArchiveEngine.Entry();
        entry.name="folder/setup.exe";
        archive.items.add(entry);
        assertFalse(GameLibrary.mayContainGame(archive));
        entry.name="folder/Start.APK";
        assertTrue(GameLibrary.mayContainGame(archive));
        for(int i=0;i<10;i++) {
            file("games/demo"+i).mkdirs();
            file("games/demo"+i+"/game.exe").createNewFile();
        }
        prefs.edit().putBoolean("importGames",false).apply();
        assertEquals(0,shelf.importExtracted(tree("games"),()->{}));
        prefs.edit().putBoolean("importGames",true).apply();
        assertEquals(10,shelf.importExtracted(tree("games"),()->{}));
        assertEquals(0,shelf.importExtracted(tree("games"),()->{}));
        find("游戏库").performClick();
        measurePage(360);
        find("加载更多 · 还剩 2 款").performClick();
        find("游戏详情").performClick();
        find("收藏").performClick();
        ViewGroup panel=(ViewGroup)find("保存修改").getParent();
        for(int i=0;i<panel.getChildCount();i++)
            if(panel.getChildAt(i) instanceof EditText)((EditText)panel.getChildAt(i)).setText("第二章");
        find("保存修改").performClick();
        find("仅收藏").performClick();
        assertNull(search(app.getWindow().getDecorView(),"加载更多 · 还剩 2 款"));
        find("游戏详情").performClick();
        assertTrue(((CheckBox)find("收藏")).isChecked());
        assertNotNull(find("第二章"));
    }

    @Test public void adaptiveThemeAndBoundedThumbnail() throws Exception {
        android.graphics.Bitmap image=android.graphics.Bitmap.createBitmap(512,128,android.graphics.Bitmap.Config.ARGB_8888);
        image.eraseColor(0xff00ff00);
        assertEquals(0xff008700,PageArtwork.sample(image));
        String name="art-"+UUID.randomUUID()+".png";
        try(FileOutputStream out=app.openFileOutput(name,0)) {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
        }
        AndroidShelf shelf=new AndroidShelf(app,prefs);
        assertTrue(shelf.read(name,128).getWidth()<=128);
        prefs.edit().putString("wall",name).putBoolean("adaptive",true).putInt("sample",0xff008700)
                .putInt("transparency",74).apply();
        app.redraw();
        java.lang.reflect.Field accent=MainActivity.class.getDeclaredField("ACCENT");
        accent.setAccessible(true);
        assertEquals(0xff008700,accent.getInt(app));
        find("设置").performClick();
        assertTrue(((CheckBox)find("主题色跟随背景图片")).isChecked());
        assertNotNull(find("背景透明度    74%"));
    }

    @Test public void backups() throws Exception {
        assertTrue(file("game/save/empty").mkdirs());
        file("backups").mkdir(); file("restored").mkdir();
        byte[] bytes={9,8,7};
        java.nio.file.Files.write(file("game/save/slot.sav").toPath(),bytes);
        pick(43,tree("game/save"));pick(45,tree("backups"));idle();
        File[] list=file("backups").listFiles();
        assertEquals(status().getText().toString(),1,list.length);
        assertTrue(list[0].getName().startsWith("Backup-"));
        assertTrue(new File(list[0],"empty").isDirectory());
        java.nio.file.Files.write(file("game/save/slot.sav").toPath(),new byte[]{6});
        pick(44,tree("backups/"+list[0].getName()));pick(45,tree("restored"));idle();
        File copy=file("restored").listFiles()[0];
        assertTrue(copy.getName().startsWith("Restored-"));
        assertArrayEquals(bytes,java.nio.file.Files.readAllBytes(new File(copy,"slot.sav").toPath()));
        assertEquals(1,file("game/save/slot.sav").length());
        assertEquals("Save stopped at 99%",100,((ProgressBar)field("progress")).getProgress());
    }
    @Test public void nestedBackup() throws Exception {
        file("game/save/backups").mkdirs();
        java.nio.file.Files.write(file("game/save/slot.sav").toPath(),new byte[]{1,2,3});
        pick(43,tree("game/save"));pick(45,tree("game/save/backups"));idle();
        assertEquals(0,file("game/save/backups").list().length);
    }
    @Test public void libraryTheme() throws Exception {
        file("game").mkdir();
        pick(40,tree("game"));idle();
        find("game");
        assertTrue(prefs.getStringSet("games",Collections.emptySet()).contains(tree("game").toString()));
        app.onBackPressed();
        app.code.setText("test");
        find("浅色模式").performClick();
        assertEquals("test",app.code.getText().toString());
        assertFalse(prefs.getBoolean("dark",true));
        find("设置").performClick();
        find("海蓝").performClick();
        assertTrue(find("设置").isSelected());
        assertEquals(0xff2457ab,prefs.getInt("accent",0));
    }
    @Test public void cleanup() throws Exception {
        File junk=new File(app.getCacheDir(),"directunzip-input-test.tmp");
        File unrelated=new File(app.getCacheDir(),"unrelated.tmp");
        File part=ResumeOutput.location(TransferPolicy.directory(app),"fixture");
        part.getParentFile().mkdirs(); part.createNewFile(); junk.createNewFile(); unrelated.createNewFile();
        find("设置").performClick();
        find("清理临时文件和断点").performClick();
        ShadowAlertDialog.getLatestAlertDialog().getButton(-1).performClick();
        idle();
        assertFalse("junk "+status().getText(),junk.exists()); assertFalse("part "+status().getText(),part.exists()); assertTrue(unrelated.exists());
    }
    private Object field(String name) throws Exception {
        java.lang.reflect.Field f=MainActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(app);
    }
    @Test public void inlineQueueAndSettingsRetainWorkAcrossTabs() throws Exception {
        app.code.setText("kept");
        find("任务中心").performClick();
        measurePage(320);
        assertTrue(find("任务中心").isSelected());
        assertTrue(find("添加文件").isShown());
        assertFalse(find("开始解压").isShown());
        assertNull(ShadowAlertDialog.getLatestAlertDialog());
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
        fixture("one.zip");fixture("two.zip");
        pick(7,doc("one.zip"));pick(7,doc("two.zip"));pick(7,doc("one.zip"));
        assertTrue(find("批量解压  ·  待处理 2 项").isShown());
        find("下移").performClick();
        find("设置").performClick();
        measurePage(320);
        assertTrue(find("设置").isSelected());
        assertFalse(find("任务中心").isSelected());
        assertTrue(find("背景与每日换图").isShown());
        assertNull(ShadowAlertDialog.getLatestAlertDialog());
        find("海蓝").performClick();
        assertTrue(find("设置").isSelected());
        find("游戏库").performClick();
        assertTrue(find("游戏资源库").isShown());
        assertFalse(find("设置").isSelected());
        find("任务中心").performClick();
        find("移除").performClick();
        assertTrue(find("one.zip").isShown());
        find("清空列表").performClick();
        assertTrue(find("暂无任务，添加压缩包后即可开始。").isShown());
        app.onBackPressed();
        assertTrue(find("首页").isSelected());
        assertEquals("kept",app.code.getText().toString());
    }

    @Test public void taskPageRunsZipQueueInPlace() throws Exception {
        assertTrue(file("results").mkdir());
        try(java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(new FileOutputStream(file("story.zip")))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("note.txt"));
            zip.write(new byte[]{1,2,3});
            zip.closeEntry();
        }
        find("批量解压").performClick();
        pick(7,doc("story.zip"));
        selectDownloads("results");
        assertTrue(find("开始批量解压").performClick());
        idle();
        assertTrue(find("任务中心").isSelected());
        ViewGroup taskBody=(ViewGroup)field("utilityBody");
        ViewGroup row=(ViewGroup)taskBody.getChildAt(1);
        assertTrue(((TextView)row.getChildAt(1)).getText().toString(),status().getText().toString().contains("已解压 1"));
        assertArrayEquals(new byte[]{1,2,3},java.nio.file.Files.readAllBytes(file("results/story/note.txt").toPath()));
        assertFalse(find("开始批量解压").isEnabled());
        assertTrue(find("清空列表").isEnabled());
        assertNull(ShadowAlertDialog.getLatestAlertDialog());
    }

    @Test public void taskPageFollowsRunningJobAndControls() throws Exception {
        CountDownLatch release=new CountDownLatch(1);
        try {
            app.beginTransfer("任务测试",job->{release.await(10,TimeUnit.SECONDS);return ()->{};});
            find("任务中心").performClick();
            assertTrue(find("暂停任务").isEnabled());
            find("暂停任务").performClick();
            assertTrue(find("继续任务").isShown());
            find("首页").performClick();
            find("任务中心").performClick();
            find("继续任务").performClick();
            assertTrue(find("暂停任务").isShown());
            find("取消任务").performClick();
            assertFalse(find("取消任务").isEnabled());
        } finally { release.countDown(); }
        idle();
        assertTrue(find("添加文件").isEnabled());
        assertFalse(find("暂停任务").isEnabled());
    }

    @Test public void progress() throws Exception {
        TextView overlay=(TextView)field("overlay");
        app.beginTransfer("运行测试",task -> {
            task.startItem("解压",0,1);
            task.progress(55);
            return ()->{};
        });
        assertEquals(View.VISIBLE,overlay.getVisibility());
        assertTrue(overlay.performClick());
        assertEquals(View.GONE,overlay.getVisibility());
        idle();
        assertEquals(View.GONE,overlay.getVisibility());
        find("设置").performClick();
        find("应用内悬浮进度").performClick();
        app.beginTransfer("关闭浮条",task -> ()->{});
        assertEquals(View.GONE,overlay.getVisibility());
        idle();
    }

    private void selectDownloads(String folder) {
        // Model a recognized local downloads volume so the production space check runs.
        String downloads="com.android.providers.downloads.documents";
        Docs volume=new Docs();
        volume.root=root;
        android.content.pm.ProviderInfo providerInfo=new android.content.pm.ProviderInfo();
        providerInfo.authority=downloads;
        volume.attachInfo(app,providerInfo);
        ShadowContentResolver.registerProviderInternal(downloads,volume);
        pick(2,DocumentsContract.buildTreeDocumentUri(downloads,folder));
    }

    private void encryptedFixture() throws Exception {
        String hex="000000146674797069736f6d0000000069736f6d0000002c6d6f6f76000000247472616b0000001c6d6469610000001468646c72000000000000000076696465000000096d64617400";
        byte[] cover=new byte[hex.length()/2];
        for(int i=0;i<cover.length;i++) cover[i]=(byte)Integer.parseInt(hex.substring(2*i,2*i+2),16);
        java.nio.file.Files.write(file("cover.mp4").toPath(),cover);
        fixture("sample.txt");
        assertTrue(file("output").mkdir());
        try(FileInputStream source=new FileInputStream(file("sample.txt"));
                FileInputStream video=new FileInputStream(file("cover.mp4"));
                OutputStream output=new FileOutputStream(file("protected.mp4"))) {
            VideoEngine.create(source.getChannel(),video.getChannel(),"sample.txt","fixture-only",output,n->{},()->{});
        }
        selectDownloads("output");
        pick(1,doc("protected.mp4"));
        idle();
    }

    private void retryPrompt() throws Exception {
        AlertDialog error=dialog();
        assertNotNull(status().getText().toString(),error);
        assertTrue(error.isShowing());
        assertEquals("解压码错误",Shadows.shadowOf(error).getTitle().toString());
        assertFalse(Shadows.shadowOf(error).getMessage().toString().contains("incorrect-secret"));
        error.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        idle();
    }

    @Test public void wrongCodeIsVisibleAndRetryUsesSameArchive() throws Exception {
        encryptedFixture();
        find("解压").performClick();
        assertEquals("请输入解压码。",app.code.getError().toString());
        app.code.setText("incorrect-secret");
        ((CheckBox)field("show")).setChecked(true);
        find("解压").performClick();
        idle();
        assertEquals(ArchiveEngine.WrongCode.HINT,status().getText().toString());
        assertEquals(0,file("output").list().length);
        assertFalse(((CheckBox)field("show")).isChecked());
        retryPrompt();
        assertEquals(0,app.code.getSelectionStart());
        assertEquals(app.code.length(),app.code.getSelectionEnd());
        assertNotNull(app.code.getError());
        find("完整性检测").performClick();
        idle();
        retryPrompt();
        app.code.setText("fixture-only");
        assertNull(app.code.getError());
        find("解压").performClick();
        idle();
        assertTrue(status().getText().toString(),status().getText().toString().contains("解压完成"));
        assertEquals(1,file("output").list().length);
        assertEquals(0,app.code.length());
    }

    private EditText queueCode() {
        ViewGroup panel=(ViewGroup)find("解压此项").getParent().getParent();
        for(int i=0;i<panel.getChildCount();i++)
            if(panel.getChildAt(i) instanceof EditText)return (EditText)panel.getChildAt(i);
        throw new AssertionError("Missing retry input");
    }

    @Test public void batchDistinguishesMissingAndRejectedCodes() throws Exception {
        encryptedFixture();
        find("任务中心").performClick();
        pick(7,doc("protected.mp4"));
        find("开始批量解压").performClick();
        idle();
        assertTrue(status().getText().toString().contains("等待解压码 1"));
        queueCode().setText("incorrect-secret");
        find("解压此项").performClick();
        idle();
        String message=status().getText().toString();
        assertTrue(message,message.contains("解压码错误 1 项") && message.contains("等待解压码 0"));
        retryPrompt();
        assertNotNull(queueCode().getError());
        queueCode().setText("fixture-only");
        find("解压此项").performClick();
        idle();
        assertTrue(status().getText().toString(),status().getText().toString().contains("已解压 1"));
        assertFalse(status().getText().toString().contains("解压码错误"));
    }

    @Test public void videoAndParts() throws Exception {
        String hex="000000146674797069736f6d0000000069736f6d0000002c6d6f6f76000000247472616b0000001c6d6469610000001468646c72000000000000000076696465000000096d64617400";
        byte[] cover=new byte[hex.length()/2];
        for(int i=0;i<cover.length;i++) cover[i]=(byte)Integer.parseInt(hex.substring(2*i,2*i+2),16);
        byte[] payload=new byte[32769]; new Random(17).nextBytes(payload);
        java.nio.file.Files.write(file("cover.mp4").toPath(),cover);
        java.nio.file.Files.write(file("readme.txt").toPath(),payload);
        file("movie.mp4").createNewFile();
        find("视频封装").performClick();
        assertTrue(find("首页").isShown());
        pick(3,doc("readme.txt"));pick(4,doc("cover.mp4"));
        find("估算大小与时间").performClick();
        idle();
        AlertDialog estimate=ShadowAlertDialog.getLatestAlertDialog();
        String summary=Shadows.shadowOf(estimate).getMessage().toString();
        assertTrue(summary,summary.contains("成品约"));
        estimate.dismiss();
        ((EditText)field("packCode")).setText("test-only");
        find("选择保存位置").performClick();
        pick(5,doc("movie.mp4"));
        assertTrue(find("任务中心").isSelected());
        idle();
        AlertDialog result=ShadowAlertDialog.getLatestAlertDialog();
        String msg=Shadows.shadowOf(result).getMessage().toString();
        assertTrue(msg,msg.contains("自动校验通过 1 个"));
        result.dismiss();
        assertTrue(file("vol").mkdir());
        ArchiveEngine.Cancellation task=()->{};
        int count=AndroidFiles.splitVideo(app,doc("movie.mp4"),tree("vol"),12000,task);
        assertEquals(3,count);
        List<Uri> files=new ArrayList<>();
        List<String> labels=Arrays.asList(file("vol").list());
        labels.sort(Collections.reverseOrder());
        for(String label:labels) files.add(doc("vol/"+label));
        try (AndroidFiles.ArchiveInput joined=AndroidFiles.openVolumes(app,files,new VolumeSet(labels),task)) {
            assertEquals(1,joined.verifyAll("test-only",p->{},task));
        }
        assertEquals(0,app.getCacheDir().listFiles(f->f.getName().startsWith("parts-")).length);
    }

    @Test public void warningAndRecovery() throws Exception {
        java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(new FileOutputStream(file("bad.zip")));
        for(String name:new String[]{"program.exe","good.txt"}) {
            byte[] bytes=new byte[]{1,2,3};
            java.util.zip.CRC32 crc=new java.util.zip.CRC32(); crc.update(bytes);
            java.util.zip.ZipEntry item=new java.util.zip.ZipEntry(name);
            item.setMethod(0);item.setSize(3);item.setCompressedSize(3);item.setCrc(crc.getValue());
            zip.putNextEntry(item);zip.write(bytes);zip.closeEntry();
        }
        zip.close();
        try (RandomAccessFile data=new RandomAccessFile(file("bad.zip"),"rw")) {
            data.seek(30+"program.exe".length());data.write(9);
        }
        pick(1,doc("bad.zip"));idle();
        String preview=((TextView)field("preview")).getText().toString();
        assertTrue(preview+" "+status().getText(),preview.contains("程序或脚本"));
        find("完整性检测").performClick();idle();
        assertFalse(status().getText().toString().contains("解压码错误"));
        assertNull(app.code.getError());
        assertNull(dialog());
        app.recover();idle();
        assertEquals(Collections.singleton("good.txt"),field("selection"));
    }
    private AlertDialog dialog() {return ShadowAlertDialog.getLatestAlertDialog();}
    private void fixture(String name) throws IOException {
        file(name).getParentFile().mkdirs();
        java.nio.file.Files.write(file(name).toPath(),new byte[]{4,5,6});
    }
    @Test public void detectFromLibraryAndBackUpOnlySelectedDirectory() throws Exception {
        fixture("game/www/save/file1.rmmzsave");
        fixture("game/www/save/info.json");
        fixture("game/www/save/extra/note.txt");
        fixture("game/Backup-old/slot.sav");
        fixture("game/Restored-123/data.sav");
        fixture("game/Chapter/SaveData/config.dat");
        fixture("game/assets/Actors.rvdata2");
        fixture("game/Game.exe");
        file("game/empty/saves").mkdirs();
        file("backups").mkdir();
        pick(40,tree("game"));idle();
        gameAction(5);idle();
        ListAdapter entries=dialog().getListView().getAdapter();
        assertEquals(2,entries.getCount());
        assertTrue(entries.getItem(0).toString().contains("game/www/save"));
        assertTrue(entries.getItem(1).toString().contains("疑似存档"));
        Shadows.shadowOf(dialog()).clickOnItem(0);
        assertTrue(Shadows.shadowOf(dialog()).getMessage().toString().contains("整个目录"));
        assertEquals(0,file("backups").list().length);
        dialog().getButton(-1).performClick();idle();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,Shadows.shadowOf(app).getNextStartedActivity().getAction());
        pick(45,tree("backups"));idle();
        assertEquals(status().getText().toString(),1,file("backups").list().length);
        File copy=file("backups").listFiles()[0];
        assertTrue(new File(copy,"file1.rmmzsave").isFile());
        assertTrue(new File(copy,"info.json").isFile());
        assertTrue(new File(copy,"extra/note.txt").isFile());
        assertFalse(new File(copy,"Game.exe").exists());
        assertTrue(file("game/www/save/file1.rmmzsave").isFile());
    }

    @Test public void mixedSaveFolderAndManualFallback() throws Exception {
        fixture("game/Save01.rvdata2");
        fixture("game/1-1-LT1.save");
        fixture("game/persistent");
        fixture("game/graphics/logo.png");
        fixture("game/Audio.dat");
        fixture("game/Game.exe");
        file("out").mkdirs();
        find("设置").performClick();
        find("自动识别存档").performClick();
        pick(46,tree("game"));idle();
        Shadows.shadowOf(dialog()).clickOnItem(0);
        String confirmation=Shadows.shadowOf(dialog()).getMessage().toString();
        assertTrue(confirmation.contains("仅匹配文件"));
        assertTrue(confirmation.contains("Save01.rvdata2"));
        assertFalse(confirmation.contains("Game.exe"));
        dialog().getButton(-1).performClick();idle();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,Shadows.shadowOf(app).getNextStartedActivity().getAction());
        pick(45,tree("out"));idle();
        assertEquals(status().getText().toString(),1,file("out").list().length);
        File copy=file("out").listFiles()[0];
        assertEquals(new HashSet<>(Arrays.asList("1-1-LT1.save","persistent","Save01.rvdata2")),
                new HashSet<>(Arrays.asList(copy.list())));
        pick(46,tree("game/graphics"));idle();
        assertTrue(Shadows.shadowOf(dialog()).getMessage().toString().contains("保存一次"));
        dialog().getButton(-3).performClick();idle();
        pick(43,tree("game/graphics"));pick(45,tree("out"));idle();
        assertEquals(2,file("out").list().length);
    }

    @Test public void detectedSaveNestedTargetAndCancel() throws Exception {
        fixture("game/sub/saves/slot.SAV");
        file("game/sub/saves/inner/out").mkdirs();
        SaveSearch scan=SaveSearch.find(app,tree("game"),()->{});
        assertEquals(1,scan.results.size());
        try {
            AndroidFiles.saveSources(app,tree("game"),tree("game/sub/saves/inner/out"),()->{},scan.results.get(0));
            fail("Destination inside detected subfolder");
        } catch(IOException expected) { assertTrue(expected.getMessage().contains("来源文件夹之外")); }
        try {
            SaveSearch.find(app,tree("game"),()->{throw new IOException("cancelled");});
            fail("Cancellation ignored");
        } catch(IOException expected) { assertEquals("cancelled",expected.getMessage()); }
        assertEquals(0,file("game/sub/saves/inner/out").list().length);
    }

    @Test public void bgiBackupKeepsSlotsAndDatabaseTogether() throws Exception {
        for (String name:new String[]{"BGI.gdb","UserData/Sakura000.sud","UserData/Sakura089.SUD",
                "全CG存档/BGI.gdb","Game.exe","data.arc","unrelated/a.sud","UserData/notes.txt",
                "UserData/cache.bin","UserData/old/a.sud"}) fixture("game/"+name);
        java.nio.file.Files.write(file("game/全CG存档/BGI.gdb").toPath(),new byte[]{9});
        file("backups").mkdir();
        pick(40,tree("game"));idle();
        gameAction(5);idle();
        ListAdapter hits=dialog().getListView().getAdapter();
        assertEquals(1,hits.getCount());
        assertTrue(hits.getItem(0).toString().contains("BGI.gdb + UserData/*.sud（2 个）"));
        Shadows.shadowOf(dialog()).clickOnItem(0);
        dialog().getButton(-1).performClick();idle();
        pick(45,tree("backups"));idle();
        assertEquals(status().getText().toString(),1,file("backups").list().length);
        File copy=file("backups").listFiles()[0];
        assertEquals(2,copy.list().length);
        assertArrayEquals(new byte[]{4,5,6},java.nio.file.Files.readAllBytes(new File(copy,"BGI.gdb").toPath()));
        assertEquals(new HashSet<>(Arrays.asList("Sakura000.sud","Sakura089.SUD")),
                new HashSet<>(Arrays.asList(new File(copy,"UserData").list())));
        SaveSearch limited=SaveSearch.find(app,tree("game/UserData"),()->{});
        assertEquals(1,limited.results.size());
        assertEquals(2,AndroidFiles.saveSources(app,tree("game/UserData"),tree("backups"),
                ()->{},limited.results.get(0)).size());
        SaveSearch scan=SaveSearch.find(app,tree("game"),()->{});
        assertTrue(file("game/BGI.gdb").renameTo(file("game/old.gdb")));
        try {
            AndroidFiles.saveSources(app,tree("game"),tree("backups"),()->{},scan.results.get(0));
            fail("Missing BGI database was ignored");
        } catch(IOException expected) { assertTrue(expected.getMessage().contains("重新识别")); }
    }

    @Test public void commonEngineBackups() throws Exception {
        File cases=new File(System.getProperty("video.case"),"save-cases.txt");
        int tested=0;
        for (String row:java.nio.file.Files.readAllLines(cases.toPath())) {
            if (row.startsWith("#") || row.isEmpty()) continue;
            String[] cols=row.split(";",-1);
            String rel=cols[0], hint=cols[1], folder=rel.split("/")[0];
            for (String name:(cols[2]+","+cols[3]).split(",")) {
                if (name.isEmpty()) continue;
                File input=file(rel+"/"+name);
                input.getParentFile().mkdirs();
                java.nio.file.Files.write(input.toPath(),name.getBytes("UTF-8"));
            }
            tested++;
            pick(46,tree(folder));idle();
            if ("-".equals(hint)) {
                assertTrue(rel,Shadows.shadowOf(dialog()).getMessage().toString().contains("保存一次"));
                dialog().dismiss();
                continue;
            }
            ListAdapter hits=dialog().getListView().getAdapter();
            assertEquals(rel,1,hits.getCount());
            assertTrue(rel+" "+hits.getItem(0),hits.getItem(0).toString().contains(hint));
            Shadows.shadowOf(dialog()).clickOnItem(0);
            dialog().getButton(-1).performClick();idle();
            String out="out"+tested;
            assertTrue(file(out).mkdir());
            pick(45,tree(out));idle();
            File[] backups=file(out).listFiles();
            assertEquals(rel+" "+status().getText(),1,backups.length);
            File copy=backups[0];
            String[] expected=cols[2].split(",");
            try (java.util.stream.Stream<java.nio.file.Path> paths=java.nio.file.Files.walk(copy.toPath())) {
                assertEquals(rel,expected.length,paths.filter(java.nio.file.Files::isRegularFile).count());
            }
            for (String name:expected)
                assertArrayEquals(rel+" "+name,name.getBytes("UTF-8"),
                        java.nio.file.Files.readAllBytes(new File(copy,name).toPath()));
        }
        assertTrue(tested>=50);
    }

    @Test public void separateOldSlotsAndPreferNumberedKagPages() throws Exception {
        for(String path:new String[]{"old/SaveData/a.sud","old/game/SaveData/b.sud","old/game/BGI.kdb",
                "old/game/BGI.hvl","old/全CG存档/BGI.sdb","local/savedata/datasu.ksd",
                "local/savedata_zh/datasu.ksd","local/savedata_zh/data_0001_01.jpg","local/全CG存档/datasu.ksd"})
            fixture(path);
        SaveSearch bgi=SaveSearch.find(app,tree("old"),()->{});
        assertEquals(2,bgi.results.size());
        assertEquals(new HashSet<>(Arrays.asList("BGI.kdb","SaveData/b.sud")),bgi.results.get(0).selected);
        assertEquals(Collections.singleton("a.sud"),bgi.results.get(1).selected);
        SaveSearch kag=SaveSearch.find(app,tree("local"),()->{});
        assertEquals(2,kag.results.size());
        assertEquals("savedata_zh",kag.results.get(0).name);
        assertEquals("savedata",kag.results.get(1).name);
    }

    @Test public void compareThenRememberAndBackUpNewSlots() throws Exception {
        for (String name:new String[]{"UnityPlayer.dll","player/slot01.amber","player/slot02.amber",
                "state/data001.blue","state/debug.log","assets/slot01.amber","music/BGM001.nwa","music/BGM002.nwa"})
            fixture("game/"+name);
        file("out").mkdirs();
        assertTrue(file("game/state/data001.blue").setLastModified(System.currentTimeMillis()-172800000L));
        SaveSearch scan=SaveSearch.find(app,tree("game"),()->{});
        assertEquals("Unity",scan.hints.engine());
        assertEquals(1,scan.results.size());
        assertTrue(scan.results.get(0).inferred);
        assertEquals(2,scan.results.get(0).selected.size());
        assertTrue(SaveSearch.detect(app,tree("game"),()->{},scan,"").results.isEmpty());
        pick(46,tree("game"));idle();
        assertEquals("开始对比",dialog().getButton(-1).getText().toString());
        dialog().getButton(-1).performClick();idle();
        assertEquals("完成检测",dialog().getButton(-1).getText().toString());
        java.nio.file.Files.write(file("game/state/data001.blue").toPath(),new byte[]{1,2,3});
        fixture("game/assets/slot02.amber");
        fixture("game/state/trace.log");
        dialog().getButton(-1).performClick();idle();
        assertEquals(1,dialog().getListView().getAdapter().getCount());
        Shadows.shadowOf(dialog()).clickOnItem(0);
        String message=Shadows.shadowOf(dialog()).getMessage().toString();
        assertTrue(message,message.contains("新增或修改 1 个"));
        assertTrue(message.contains("data001.blue"));
        fixture("game/state/data002.blue");
        fixture("game/state/slot1.other");
        dialog().getButton(-3).performClick();idle();
        String key=SaveHints.key(tree("game"));
        assertTrue(prefs.contains(key));
        assertFalse(prefs.getString(key,"").contains("blue"));
        assertFalse(prefs.contains(SaveHints.key(tree("game/player"))));
        assertEquals(0,file("out").list().length);
        Shadows.shadowOf(dialog()).clickOnItem(0);
        message=Shadows.shadowOf(dialog()).getMessage().toString();
        assertTrue(message,message.contains("已记住"));
        assertTrue(message.contains("data002.blue"));
        assertFalse(message.contains("slot1.other"));
        dialog().getButton(-1).performClick();idle();
        pick(45,tree("out"));idle();
        assertEquals(1,file("out").list().length);
        assertEquals(new HashSet<>(Arrays.asList("data001.blue","data002.blue")),
                new HashSet<>(Arrays.asList(file("out").listFiles()[0].list())));
        pick(46,tree("game"));idle();
        dialog().getButton(-2).performClick();idle();
        assertFalse(prefs.contains(key));
    }

    @Test public void comparisonKeepsKnownRpgSave() throws Exception {
        fixture("game/Game.exe");
        SaveSearch before=SaveSearch.find(app,tree("game"),()->{});
        fixture("game/Save01.rvdata2");
        SaveSearch after=SaveSearch.detect(app,tree("game"),()->{},before,"");
        assertEquals(1,after.results.size());
        assertFalse(after.results.get(0).inferred);
        assertTrue(after.results.get(0).scope().contains("变化 1 个"));
    }

    @Test public void gameLibraryBatchAndChildScopes() throws Exception {
        fixture("library/game/start.exe");
        fixture("library/game/cover.png");
        fixture("library/game/save/one.sav");
        fixture("library/other/install.apk");
        fixture("library/other/save/two.sav");
        fixture("library/redist/setup.exe");
        fixture("library/补丁＆附件/temp/BGI.chs.exe");
        fixture("library/tools/Bandizip X64.exe");
        fixture("library/game/patches/game.exe");
        fixture("library/WinRAR/tool.exe");
        file("out").mkdirs();
        pick(47,tree("library"));idle();
        assertEquals(2,dialog().getListView().getAdapter().getCount());
        dialog().getButton(-1).performClick();idle();
        Set<String> games=prefs.getStringSet("games",Collections.emptySet());
        assertEquals(2,games.size());
        Uri game=DocumentsContract.buildDocumentUriUsingTree(tree("library"),"library/game");
        assertTrue(games.contains(game.toString()));
        assertTrue(prefs.contains("art:"+game));
        assertEquals("library/game",DocumentsContract.getDocumentId(AndroidFiles.root(game)));
        assertEquals(GameLibrary.identity(tree("library/game")),GameLibrary.identity(game));
        SaveSearch scan=SaveSearch.find(app,game,()->{});
        assertEquals(1,scan.results.size());
        assertEquals("library/game/save",scan.results.get(0).id);
        for(VideoEngine.SourceEntry entry:AndroidFiles.folderSources(app,game,Uri.EMPTY,()->{}))
            assertFalse(new String(entry.name,"UTF-8").contains("other"));
        pick(40,tree("library/game"));idle();
        assertEquals(2,prefs.getStringSet("games",Collections.emptySet()).size());
        String memory=SaveHints.remember(scan.results.get(0));
        prefs.edit().putString(SaveHints.key(game),memory).apply();
        gameAction(7);idle();
        dialog().getButton(-1).performClick();idle();
        pick(48,tree("out"));idle();
        assertEquals(tree("out").toString(),prefs.getString("auto:"+game,""));
        prefs.edit().putString("playing",game.toString()).putLong("started",System.currentTimeMillis()-65000).apply();
        find("返回解压").performClick();find("游戏库").performClick();
        search(app.getWindow().getDecorView(),"结束游玩 · game").performClick();
        dialog().getButton(-1).performClick();idle();
        assertFalse(prefs.contains("playing"));
        assertTrue(prefs.getLong("played:"+game,0)>=65000);
        assertEquals(1,file("out").list().length);
        assertArrayEquals(new String[]{"one.sav"},file("out").listFiles()[0].list());
    }

    @Test public void packagingCacheIsOptInAndReusesExistingPart() throws Exception {
        File dir=TransferPolicy.directory(app);
        dir.mkdirs();
        File old=ResumeOutput.location(dir,"pack\nfixture");
        assertTrue(old.createNewFile());
        try {
            for(int choice=0;choice<3;choice++) {
                if(choice!=0) prefs.edit().putBoolean("resume",choice==1).apply();
                TransferPolicy policy=new TransferPolicy(app,prefs);
                try(OutputStream out=policy.video(new ByteArrayOutputStream(),doc("out"),"fixture",()->{})) {
                    assertEquals(choice!=2,policy.canResume);
                }
                try(OutputStream out=policy.video(new ByteArrayOutputStream(),doc("out"),"fresh",()->{})) {
                    assertEquals(choice==1,policy.canResume);
                }
            }
        } finally {old.delete();}
    }

    private ComponentName launcher(String pkg,String label) {
        return launcher(pkg,label,ApplicationInfo.CATEGORY_UNDEFINED,0,".Play",true);
    }
    private ComponentName launcher(String pkg,String label,int category,int flags,String activity,boolean exported) {
        android.content.pm.ResolveInfo info=new android.content.pm.ResolveInfo();
        info.nonLocalizedLabel=label;
        info.activityInfo=new android.content.pm.ActivityInfo();
        info.activityInfo.applicationInfo=new android.content.pm.ApplicationInfo();
        info.activityInfo.applicationInfo.packageName=pkg;
        info.activityInfo.packageName=pkg;
        info.activityInfo.applicationInfo.category=category;
        info.activityInfo.applicationInfo.flags=flags;
        info.activityInfo.name=activity.startsWith(".")?pkg+activity:activity;
        info.activityInfo.exported=exported;
        Shadows.shadowOf(app.getPackageManager()).addResolveInfoForIntent(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),info);
        return new ComponentName(pkg,info.activityInfo.name);
    }

    private Set<String> libraryKeys() {
        return prefs.getStringSet("games",Collections.emptySet());
    }
    @Test public void scanAddsOnlyLaunchableGamesAndKeepsOnePerPackage() throws Exception {
        launcher("example.cloud","游戏云盘");
        launcher("com.siglus.sayagatari1","咲夜叙");
        launcher("example.legacy","旧游戏",ApplicationInfo.CATEGORY_UNDEFINED,ApplicationInfo.FLAG_IS_GAME,".Play",true);
        launcher("example.moon","月之声",ApplicationInfo.CATEGORY_GAME,0,".Play",true);
        launcher("example.moon","月之声 HD",ApplicationInfo.CATEGORY_GAME,0,".Other",true);
        launcher("example.social","游戏圈",ApplicationInfo.CATEGORY_SOCIAL,0,"com.unity3d.player.UnityPlayerActivity",true);
        launcher("example.off","停用",ApplicationInfo.CATEGORY_GAME,ApplicationInfo.FLAG_SUSPENDED,".Play",true);
        launcher("example.private","隐藏",ApplicationInfo.CATEGORY_GAME,0,".Play",false);
        launcher(app.getPackageName(),"解读",ApplicationInfo.CATEGORY_GAME,0,".Test",true);
        find("游戏库").performClick();
        assertFalse(((CheckBox)find("进入游戏库时自动扫描")).isChecked());
        assertTrue(libraryKeys().isEmpty());
        find("扫描已安装游戏").performClick();idle();
        assertEquals(new HashSet<>(Arrays.asList("package:example.moon","package:example.legacy",
                "package:com.siglus.sayagatari1")),libraryKeys());
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
        find("扫描已安装游戏").performClick();idle();
        assertEquals(3,libraryKeys().size());
        find("已安装 · com.siglus.sayagatari1");
    }

    @Test public void installedGameCanRenameLaunchAndFinishWithoutTree() throws Exception {
        ComponentName component=launcher("com.siglus.sayagatari1","咲夜叙");
        String key=InstalledGames.key(component.getPackageName());
        find("游戏库").performClick();
        find("进入游戏库时自动扫描").performClick();idle();
        assertEquals(Collections.singleton(key),libraryKeys());
        find("管理").performClick();
        assertEquals(3,dialog().getListView().getCount());
        Shadows.shadowOf(dialog()).clickOnItem(0);
        ((EditText)search(dialog().getWindow().getDecorView(),"咲夜叙")).setText("妖刀");
        dialog().getButton(-1).performClick();idle();
        find("返回解压").performClick();
        find("游戏库").performClick();idle();
        find("妖刀");
        find("启动").performClick();
        Intent opened=Shadows.shadowOf(app).getNextStartedActivity();
        assertEquals(component,opened.getComponent());
        assertEquals(Intent.ACTION_MAIN,opened.getAction());
        assertNull(opened.getData());
        assertEquals(key,prefs.getString("playing",""));
        prefs.edit().putLong("started",System.currentTimeMillis()-60000).apply();
        find("游戏库").performClick();idle();
        find("结束游玩 · 妖刀").performClick();
        dialog().getButton(-1).performClick();idle();
        assertTrue(prefs.getLong("played:"+key,0)>=60000);
    }

    @Test public void scanOnOpenHonorsRemovalAndManualRestore() throws Exception {
        launcher("com.siglus.first","第一章");
        find("游戏库").performClick();
        find("进入游戏库时自动扫描").performClick();idle();
        find("管理").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(2);
        assertTrue(libraryKeys().isEmpty());
        launcher("com.siglus.second","第二章");
        find("返回解压").performClick();
        find("游戏库").performClick();idle();
        assertEquals(Collections.singleton("package:com.siglus.second"),libraryKeys());
        find("从应用补充").performClick();idle();
        ListView options=dialog().getListView();
        int index=-1;
        for(int i=0;i<options.getCount();i++)
            if(options.getItemAtPosition(i).toString().contains("com.siglus.first")) index=i;
        assertTrue(index>=0);
        options.performItemClick(null,index,options.getItemIdAtPosition(index));
        dialog().getButton(-1).performClick();idle();
        assertEquals(2,libraryKeys().size());
        assertFalse(prefs.contains("skipGame:com.siglus.first"));
        find("进入游戏库时自动扫描").performClick();
        launcher("com.siglus.third","第三章");
        find("返回解压").performClick();
        find("游戏库").performClick();idle();
        assertEquals(2,libraryKeys().size());
    }

    @Test public void folderAndInstalledGameMergeInBothDirections() throws Exception {
        launcher("com.siglus.first","第一章");
        file("第一章").mkdirs();
        find("游戏库").performClick();
        find("扫描已安装游戏").performClick();idle();
        android.graphics.Bitmap pic=android.graphics.Bitmap.createBitmap(24,18,android.graphics.Bitmap.Config.ARGB_8888);
        try(FileOutputStream image=new FileOutputStream(file("image.png"))) {
            assertTrue(pic.compress(android.graphics.Bitmap.CompressFormat.PNG,100,image));
        }
        String old="package:com.siglus.first";
        prefs.edit().putString("alias:"+old,"别名").putLong("played:"+old,120000)
                .putString("art:"+old,doc("image.png").toString()).apply();
        Uri game=tree("第一章");
        find("添加游戏文件夹").performClick();
        pick(40,game);idle();
        assertEquals(Collections.singleton(game.toString()),libraryKeys());
        assertEquals(120000,prefs.getLong("played:"+game,0));
        assertEquals("别名",prefs.getString("alias:"+game,""));
        assertEquals(doc("image.png").toString(),prefs.getString("art:"+game,""));
        assertFalse(prefs.contains("app:"+old));
        idle();
        ViewGroup row=(ViewGroup)find("别名").getParent();
        assertEquals(24,((ImageView)row.getChildAt(0)).getDrawable().getIntrinsicWidth());
        find("扫描已安装游戏").performClick();idle();
        assertEquals(Collections.singleton(game.toString()),libraryKeys());
        assertEquals(120000,prefs.getLong("played:"+game,0));
    }

    @Test public void missingInstalledGameNeverUsesFolderResolver() throws Exception {
        String key="package:example.missing";
        prefs.edit().putStringSet("games",Collections.singleton(key))
             .putString("game:"+key,"旧游戏").putString("app:"+key,"example.missing/.Old")
             .putLong("played:"+key,65000).apply();
        find("游戏库").performClick();
        find("扫描已安装游戏").performClick();idle();
        assertFalse(prefs.contains("app:"+key));
        find("启动").performClick();idle();
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
        assertEquals(65000,prefs.getLong("played:"+key,0));
        ComponentName updated=launcher("example.missing","重装游戏");
        find("扫描已安装游戏").performClick();idle();
        assertEquals(updated.flattenToString(),prefs.getString("app:"+key,""));
        assertEquals(65000,prefs.getLong("played:"+key,0));
    }

    @Test public void folderMatchesInstalledGameAndStartsDirectly() throws Exception {
        launcher("example.cloud","云盘");
        ComponentName expected=launcher("example.sakuya","咲夜叙 - 妖刀的约定");
        String name="【安卓直装】咲夜叙-妖刀的约定";
        file(name).mkdirs();
        find("游戏库").performClick();
        View panel=app.getWindow().getDecorView();
        search(panel,"添加后立即启动").performClick();
        search(panel,"添加游戏文件夹").performClick();
        ShadowActivity.IntentForResult pick=Shadows.shadowOf(app).getNextStartedActivityForResult();
        assertEquals(49,pick.requestCode);
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,pick.intent.getAction());
        Shadows.shadowOf(app).getNextStartedActivity();
        pick(49,tree(name));idle();
        assertEquals(expected.flattenToString(),prefs.getString("app:"+tree(name),""));
        assertEquals(expected,Shadows.shadowOf(app).getNextStartedActivity().getComponent());
        assertEquals(tree(name).toString(),prefs.getString("playing",""));
    }

    @Test public void apkOnlyAllowsShortZeroAlignmentPadding() throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("AndroidManifest.xml"));
            zip.write(new byte[]{1,2,3});
        }
        byte[] original=bytes.toByteArray();
        int end=original.length-22,dir=ArchiveEngine.i32(original,end+16);
        for(int pad=1;pad<=3;pad++) {
            byte[] raw=new byte[original.length+pad];
            System.arraycopy(original,0,raw,0,end);
            System.arraycopy(original,end,raw,end+pad,22);
            java.nio.ByteBuffer data=java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            data.putShort(dir+30,(short)pad);
            data.putInt(end+pad+12,end-dir+pad);
            try(RandomAccessFile apk=new RandomAccessFile(file("alignment.apk"),"rw")) {
                apk.setLength(0);
                apk.write(raw);
                assertEquals("AndroidManifest.xml",ArchiveEngine.inspectApk(apk.getChannel(),()->{}).items.get(0).name);
                assertThrows(IOException.class,()->ArchiveEngine.inspect(apk.getChannel(),()->{}));
                apk.seek(end+pad-1);
                apk.write(1);
                assertThrows(IOException.class,()->ArchiveEngine.inspectApk(apk.getChannel(),()->{}));
            }
        }
    }

    @Test public void apkIdentityBeatsLabelsAndRejectsUninstalledGames() throws Exception {
        fixture("云盘/android/real.apk");
        fixture("云盘/backup-old/ignore.apk");
        GameLibrary.Game game=GameLibrary.scan(app,tree("云盘"),false,()->{}).single();
        assertEquals(1,game.apks.size());
        ComponentName expected=launcher("example.rpg","星光");
        launcher("example.cloud","云盘");
        List<GameResolver.Entry> apps=GameResolver.installed(app);
        Set<String> ids=Collections.singleton("example.rpg");
        assertEquals(expected,GameResolver.match(game,ids,apps).direct.component);
        game.overflow=true;
        assertEquals(expected,GameResolver.match(game,ids,apps).direct.component);
        assertTrue(GameResolver.match(game,Collections.singleton("example.missing"),apps).matches.isEmpty());
        java.nio.file.Files.copy(new File("app.apk").toPath(),file("云盘/android/real.apk").toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        assertEquals("cn.directunzip.publicapp",GameResolver.packageId(app,game.apks.keySet().iterator().next(),()->{}));
        // A known, uninstalled package must not fall back to an unrelated app with the folder's name.
        assertTrue(GameResolver.resolve(app,game,apps,()->{}).matches.isEmpty());
        for(File cached:app.getCacheDir().listFiles((dir,name)->name.startsWith("game-manifest-"))) {
            // Robolectric's Windows asset mapping prevents unlink until its JVM exits.
            assertTrue(System.getProperty("os.name").startsWith("Windows"));
            assertThrows(java.nio.file.FileSystemException.class,()->java.nio.file.Files.delete(cached.toPath()));
        }
    }

    @Test public void bilingualFolderBindsWithoutPickerAndRenameDoesNotChangeIdentity() throws Exception {
        String folder="【安卓直装】咲夜叙-妖刀的约定- サヤガタリ-妖刀の約束-";
        Uri game=tree(folder);
        file(folder).mkdirs();
        ComponentName expected=launcher("com.siglus.sayagatari1","咲夜叙-妖刀的约定");
        launcher("example.other","云盘");
        pick(40,game);idle();
        assertEquals(expected.flattenToString(),prefs.getString("app:"+game,""));
        prefs.edit().putLong("played:"+game,73000).putString("auto:"+game,"target").apply();
        find("管理").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(9);
        EditText input=(EditText)search(dialog().getWindow().getDecorView(),folder);
        input.setText("  咲夜 · 收藏  ");
        dialog().getButton(-1).performClick();idle();
        find("咲夜 · 收藏");
        app.onBackPressed();
        find("游戏库").performClick();
        find("咲夜 · 收藏");
        find("管理").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(8);idle();
        find("咲夜 · 收藏");
        assertEquals("target",prefs.getString("auto:"+game,""));
        assertEquals(73000,prefs.getLong("played:"+game,0));
        find("管理").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(9);
        dialog().getButton(-3).performClick();idle();
        find(folder);
        assertFalse(prefs.contains("alias:"+game));
        find("启动").performClick();idle();
        assertEquals(expected,Shadows.shadowOf(app).getNextStartedActivity().getComponent());
    }

    @Test public void similarPrefixDoesNotLaunchWrongSequel() throws Exception {
        launcher("example.first","星光物语");
        file("星光物语2").mkdirs();
        pick(49,tree("星光物语2"));idle();
        assertFalse(prefs.contains("playing"));
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
    }

    @Test public void ambiguousNamesOnlyShowMatchingAppsAndRememberChoice() throws Exception {
        launcher("example.a","月之声");
        launcher("example.b","月之声");
        launcher("example.storage","云盘");
        file("月之声").mkdirs();
        Uri game=tree("月之声");
        pick(40,game);idle();
        assertFalse(prefs.contains("app:"+game));
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
        search(app.getWindow().getDecorView(),"启动").performClick();idle();
        ListAdapter list=dialog().getListView().getAdapter();
        assertEquals(2,list.getCount());
        for(int i=0;i<2;i++) assertTrue(list.getItem(i).toString().startsWith("月之声"));
        Shadows.shadowOf(dialog()).clickOnItem(0);
        ComponentName selected=Shadows.shadowOf(app).getNextStartedActivity().getComponent();
        assertEquals(selected.flattenToString(),prefs.getString("app:"+game,""));
    }

    @Test public void refreshReplacesOnlyLaunchBindingAndNeverStartsGame() throws Exception {
        Uri game=tree("月之声");
        ComponentName expected=launcher("example.game","月之声");
        file("月之声").mkdirs();
        prefs.edit().putString("app:"+game,"example.old/.Old").putLong("played:"+game,87000)
                .putString("auto:"+game,"target").apply();
        pick(40,game);idle();
        assertEquals("example.old/.Old",prefs.getString("app:"+game,""));
        search(app.getWindow().getDecorView(),"管理").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(8);idle();
        assertEquals(expected.flattenToString(),prefs.getString("app:"+game,""));
        assertEquals(87000,prefs.getLong("played:"+game,0));
        assertEquals("target",prefs.getString("auto:"+game,""));
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
    }

    @Test public void oldLibraryEntryAutoResolvesOnFirstLaunch() throws Exception {
        Uri game=tree("雨之歌");
        file("雨之歌").mkdirs();
        ComponentName expected=launcher("example.rain","雨之歌");
        prefs.edit().putStringSet("games",Collections.singleton(game.toString()))
                .putString("game:"+game,"雨之歌").apply();
        find("游戏库").performClick();
        search(app.getWindow().getDecorView(),"启动").performClick();idle();
        assertEquals(expected,Shadows.shadowOf(app).getNextStartedActivity().getComponent());
    }

    @Test public void batchBindsWithoutStartingAndSinglePrefersRootApk() throws Exception {
        launcher("example.moon","月之声");
        fixture("合集/月之声/scene.pck");
        pick(47,tree("合集"));idle();
        dialog().getButton(-1).performClick();idle();
        Uri child=DocumentsContract.buildDocumentUriUsingTree(tree("合集"),"合集/月之声");
        assertTrue(prefs.contains("app:"+child));
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
        fixture("folder/main.apk");
        fixture("folder/tools/utility.apk");
        GameLibrary.Game single=GameLibrary.scan(app,tree("folder"),false,()->{}).single();
        assertEquals(Collections.singletonList("main.apk"),new ArrayList<>(single.apks.values()));
        assertEquals(2,GameLibrary.scan(app,tree("folder"),true,()->{}).games.size());
    }

    @Test public void windowsGameDoesNotOpenUnrelatedApplications() throws Exception {
        launcher("example.storage","云盘");
        fixture("云盘/start.exe");
        pick(40,tree("云盘"));idle();
        search(app.getWindow().getDecorView(),"启动").performClick();idle();
        assertTrue(Shadows.shadowOf(dialog()).getMessage().toString().contains("EXE"));
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
        assertFalse(prefs.contains("playing"));
    }

    @Test @Config(qualifiers="zh-rCN-w320dp-h480dp")
    public void compactLibraryWrapsAndKeepsControlsReachable() throws Exception {
        String title="【安卓直装】咲夜叙-妖刀的约定- サヤガタリ-妖刀の約束-";
        file(title).mkdirs();
        pick(40,tree(title));idle();
        View root=app.getWindow().getDecorView();
        root.measure(View.MeasureSpec.makeMeasureSpec(app.dp(300),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(app.dp(440),View.MeasureSpec.AT_MOST));
        root.layout(0,0,root.getMeasuredWidth(),root.getMeasuredHeight());
        TextView name=search(root,title);
        assertTrue(name.getWidth()>app.dp(155));
        assertEquals(0,name.getLayout().getEllipsisCount(name.getLineCount()-1));
        for(String text:new String[]{"管理","启动","扫描已安装游戏","从应用补充","批量扫描添加","添加游戏文件夹","返回解压"}) {
            TextView button=search(root,text);
            assertTrue(text,button.getHeight()>=app.dp(48));
            assertTrue(text,button.getBackground() instanceof android.graphics.drawable.RippleDrawable);
            assertNotNull(button.getStateListAnimator());
            assertTrue(text,button.isClickable());
        }
        assertTrue(search(root,"管理").getTop()>=search(root,"启动").getBottom());
        search(root,"管理").performClick();
        assertEquals(10,dialog().getListView().getCount());
    }

    @Test public void gameSessionLaunchFinishAndDiscard() throws Exception {
        file("game").mkdirs();
        Uri game=tree("game");
        ComponentName component=new ComponentName("example.offline","example.offline.Play");
        prefs.edit().putString("app:"+game,component.flattenToString()).apply();
        pick(40,game);idle();
        search(app.getWindow().getDecorView(),"启动").performClick();
        Intent launch=Shadows.shadowOf(app).getNextStartedActivity();
        assertEquals(Intent.ACTION_MAIN,launch.getAction());
        assertEquals(component,launch.getComponent());
        assertEquals(game.toString(),prefs.getString("playing",""));
        long started=prefs.getLong("started",-1);
        assertEquals(0,GameLibrary.finish(prefs,tree("other"),started+55,true));
        assertEquals(65000,GameLibrary.finish(prefs,game,started+65000,true));
        assertEquals(0,GameLibrary.finish(prefs,game,started+78000,true));
        prefs.edit().putString("playing",game.toString()).putLong("started",started).apply();
        GameLibrary.finish(prefs,game,started+85000,false);
        assertEquals(65000,prefs.getLong("played:"+game,0));
        assertEquals("0 小时 1 分 5 秒",GameLibrary.duration(65000));
    }

    @Test public void pauseOnSwitchAndLockAndHonorEveryTimeout() {
        for(int minutes:new int[]{1,3,5,10}) {
            PlayClock clock=new PlayClock("example.play",1000,minutes);
            assertFalse(clock.expired(1000000));
            clock.event(1,"example.play","A",1200);
            clock.event(1,"example.play","B",1500);
            clock.event(2,"example.play","A",1600);
            assertTrue(clock.running);
            clock.event(1,"other",null,2200);
            assertFalse(clock.running);
            assertEquals(1000,clock.elapsed(3000));
            clock.event(1,"example.play","B",3500);
            assertTrue(clock.running);
            clock.event(android.app.usage.UsageEvents.Event.SCREEN_NON_INTERACTIVE,"android",null,4000);
            clock.sample(5000,true);
            assertEquals(1500,clock.elapsed(5000));
            clock.sample(6000,false);
            assertTrue(clock.running);
            clock.event(2,"example.play","B",8000);
            clock.event(1,"example.play","B",5000); // ignored if before cursor
            clock.sample(8500,false);
            assertFalse(clock.expired(8000+minutes*60000L-1));
            assertTrue(clock.expired(8000+minutes*60000L));
            assertEquals(3500,clock.elapsed(8000+minutes*60000L));
        }
    }

    @Test public void sleepingPhoneDoesNotMergeTwoSessions() {
        PlayClock clock=new PlayClock("game",0,1);
        clock.event(1,"game","Main",1000);
        clock.event(2,"game","Main",4000);
        clock.event(1,"game","Main",65000);
        clock.sample(70000,false);
        assertTrue(clock.expired(70000));
        assertTrue(clock.front);
        assertFalse(clock.running);
        assertEquals(3000,clock.elapsed(70000));
    }

    @Test public void optInAndManualFallback() throws Exception {
        Uri game=tree("game");
        file("game").mkdirs();
        prefs.edit().putString("app:"+game,"example.play/.Game").apply();
        pick(40,game);idle();
        search(app.getWindow().getDecorView(),"游戏计时 · 手动").performClick();
        assertEquals(5,dialog().getListView().getCount());
        Shadows.shadowOf(dialog()).clickOnItem(4);
        dialog().getButton(-1).performClick();idle();
        assertTrue(prefs.getBoolean("autoClock",false));
        assertEquals(10,PlayClock.minutes(prefs));
        dialog().dismiss();
        find("游戏库").performClick();
        search(app.getWindow().getDecorView(),"启动").performClick();
        assertFalse(prefs.contains("playing"));
        dialog().getButton(-3).performClick();idle();
        assertTrue(prefs.contains("playing"));
        assertFalse(prefs.contains("playToken"));
        GameLibrary.finish(prefs,game,System.currentTimeMillis(),false);
        find("游戏库").performClick();
        search(app.getWindow().getDecorView(),"游戏计时 · 自动 · 10 分钟").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(0);
        assertFalse(prefs.getBoolean("autoClock",true));
    }

    private String startSession(long since) {
        Shadows.shadowOf(app.getSystemService(AppOpsManager.class)).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),app.getPackageName(),AppOpsManager.MODE_ALLOWED);
        assertTrue(PlayService.allowed(app));
        PlayService.begin(app,prefs,tree("game"),new ComponentName("example.play","example.play.Game"),"");
        prefs.edit().putLong("started",since).putInt("awayMinutes",1).apply();
        return prefs.getString("playToken",null);
    }

    private void waitSession(boolean complete) throws Exception {
        for(int i=0;i<680;i++) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            if(complete?!prefs.contains("playToken"):prefs.getLong("playElapsed",0)>0) return;
            Thread.sleep(15);
        }
        fail("Session state: "+prefs.getString("playResult","pending"));
    }

    @Test public void sessionServiceTimeoutAndDuplicateEnd() throws Exception {
        long now=System.currentTimeMillis();
        String id=startSession(now-100000);
        ShadowUsageStatsManager events=Shadows.shadowOf(app.getSystemService(android.app.usage.UsageStatsManager.class));
        events.addEvent("example.play",now-95000,1);
        events.addEvent("example.play",now-70000,2);
        PlayService service=Robolectric.buildService(PlayService.class).create().get();
        try {
            service.onStartCommand(new Intent().putExtra("session",id),0,1);
            waitSession(true);
            assertEquals(25000,prefs.getLong("played:"+tree("game"),0));
            assertFalse(PlayService.settle(prefs,id,25000,true,"duplicate"));
            assertEquals(25000,prefs.getLong("played:"+tree("game"),0));
        } finally {service.onDestroy();}
    }

    private Uri sharedGame() throws Exception {
        file("shared").mkdirs();
        file("out").mkdirs();
        String key=InstalledGames.key("example.play");
        prefs.edit().putStringSet("games",Collections.singleton(key))
                .putString("game:"+key,"第一章").putString("alias:"+key,"我的别名")
                .putString(SharedSaves.ROOT,tree("shared").toString())
                .putString(SharedSaves.OUTPUT,tree("out").toString()).apply();
        return Uri.parse(key);
    }

    @Test public void onePairOfGrantsForAllAppsAndManualEnd() throws Exception {
        launcher("com.siglus.first","第一章");
        launcher("com.siglus.second","第二章");
        fixture("shared/com.siglus.first/files/saves/one.sav");
        fixture("shared/第二章/save/two.sav");
        fixture("shared/com.siglus.first/files/saves/private.txt");
        file("out").mkdirs();
        find("游戏库").performClick();
        find("扫描已安装游戏").performClick();idle();
        find("批量存档备份").performClick();
        dialog().getButton(-1).performClick();idle();
        pick(50,tree("shared"));
        dialog().getButton(-1).performClick();idle();
        pick(51,tree("out"));idle();
        assertFalse(prefs.contains(SharedSaves.ROOT));
        assertTrue(dialog().findViewById(android.R.id.message) instanceof TextView);
        assertTrue(((TextView)dialog().findViewById(android.R.id.message)).getText().toString().contains("2 / 2"));
        dialog().getButton(-1).performClick();idle();
        assertEquals(5,dialog().getListView().getCount());
        Shadows.shadowOf(dialog()).clickOnItem(0);
        assertEquals(tree("shared").toString(),prefs.getString(SharedSaves.ROOT,""));
        assertEquals(tree("out").toString(),prefs.getString(SharedSaves.OUTPUT,""));
        assertFalse(prefs.getBoolean("autoClock",false));
        find("启动").performClick();idle();
        String key=prefs.getString("playing","");
        assertTrue(key.startsWith("package:com.siglus."));
        String pkg=Uri.parse(key).getSchemeSpecificPart();
        boolean first=pkg.endsWith("first");
        String name=first?"one.sav":"two.sav";
        java.nio.file.Files.write(file(first?"shared/com.siglus.first/files/saves/one.sav":
                "shared/第二章/save/two.sav").toPath(),new byte[]{7});
        find("游戏库").performClick();
        find("结束游玩 · "+GameLibrary.title(prefs,key)).performClick();
        dialog().getButton(-1).performClick();idle();
        assertFalse(prefs.contains("manualBase"));
        assertEquals(status().getText().toString(),1,file("out").list().length);
        File backup=file("out").listFiles()[0];
        assertTrue(backup.getName().startsWith("Backup-"+pkg+"-"));
        assertArrayEquals(new String[]{name},backup.list());
        assertArrayEquals(new byte[]{7},java.nio.file.Files.readAllBytes(new File(backup,name).toPath()));
        find("批量存档备份 · 已开启").performClick();
        dialog().getButton(-3).performClick();idle();
        dialog().getButton(-3).performClick();idle();
        assertFalse(prefs.contains(SharedSaves.ROOT));
        assertFalse(prefs.contains(SharedSaves.OUTPUT));
        assertTrue(backup.exists());
    }

    @Test public void autoServiceDetectsFirstSaveAfterLaunch() throws Exception {
        Uri game=sharedGame();
        String before=SaveBackup.fingerprint(app,prefs,game,tree("out"),()->{});
        Shadows.shadowOf(app.getSystemService(AppOpsManager.class)).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),app.getPackageName(),AppOpsManager.MODE_ALLOWED);
        long now=System.currentTimeMillis();
        PlayService.begin(app,prefs,game,new ComponentName("example.play","example.play.Game"),before);
        prefs.edit().putLong("started",now-100000).putInt("awayMinutes",1).apply();
        ShadowUsageStatsManager events=Shadows.shadowOf(app.getSystemService(android.app.usage.UsageStatsManager.class));
        events.addEvent("example.play",now-90000,1);
        events.addEvent("example.play",now-70000,2);
        fixture("shared/example.play/saves/new.sav");
        fixture("shared/example.play/saves/extra.txt");
        fixture("shared/other/saves/other.sav");
        PlayService service=Robolectric.buildService(PlayService.class).create().get();
        try {
            service.onStartCommand(new Intent().putExtra("session",prefs.getString("playToken","")),0,1);
            waitSession(true);
            assertEquals(prefs.getString("playResult",""),1,file("out").list().length);
            assertArrayEquals(new String[]{"new.sav"},file("out").listFiles()[0].list());
            assertEquals(20000,prefs.getLong("played:"+game,0));
            assertFalse(prefs.contains("playBase"));
        } finally {service.onDestroy();}
    }

    @Test public void sharedBackupRejectsGuessesDuplicatesAndNestedDestination() throws Exception {
        Uri game=sharedGame(),root=tree("shared"),out=tree("out");
        fixture("shared/我的别名/saves/one.sav");
        fixture("shared/example.play.extra/saves/one.sav");
        fixture("shared/example.play/Backup-old/one.sav");
        fixture("shared/第一章/saves/settings.json");
        assertNull(new SharedSaves(app,prefs,root,out,()->{}).find(game));
        fixture("shared/第一章/saves/one.sav");
        String base=SaveBackup.fingerprint(app,prefs,game,out,()->{});
        assertTrue(SaveBackup.changed(app,prefs,game,out,root.toString(),base,()->{},1).contains("跳过"));
        try {new SharedSaves(app,prefs,root,tree("shared/第一章/saves"),()->{});fail();}
        catch(IOException expected) {assertTrue(expected.getMessage().contains("之外"));}
        fixture("shared/example.play/second/two.sav");
        try {SaveBackup.changed(app,prefs,game,out,root.toString(),base,()->{},1);fail();}
        catch(IOException expected) {assertTrue(expected.getMessage().contains("多个"));}
        assertEquals(0,file("out").list().length);
    }

    @Test public void sharedBackupRejectsSameTitleLocationChangeAndRevocation() throws Exception {
        Uri game=sharedGame(),root=tree("shared"),out=tree("out");
        fixture("shared/第一章/saves/one.sav");
        String base=SaveBackup.fingerprint(app,prefs,game,out,()->{});
        String second=InstalledGames.key("example.twin");
        prefs.edit().putStringSet("games",new HashSet<>(Arrays.asList(game.toString(),second)))
                .putString("game:"+second,"第一章").apply();
        SharedSaves scan=new SharedSaves(app,prefs,root,out,()->{});
        assertNull(scan.find(game));
        assertNull(scan.find(Uri.parse(second)));
        fixture("shared/example.play/saves/two.sav");
        try {SaveBackup.changed(app,prefs,game,out,root.toString(),base,()->{},1);fail();}
        catch(IOException expected) {assertTrue(expected.getMessage().contains("位置已变化"));}
        prefs.edit().remove(SharedSaves.ROOT).apply();
        try {SaveBackup.changed(app,prefs,game,out,root.toString(),base,()->{},1);fail();}
        catch(IOException expected) {assertTrue(expected.getMessage().contains("设置已变化"));}
        assertEquals(0,file("out").list().length);
    }

    @Test public void serviceBacksUpOnlyAfterAwayDeadline() throws Exception {
        fixture("game/save/one.sav");
        file("out").mkdirs();
        Uri game=tree("game"),target=tree("out");
        SaveSearch.Folder hit=SaveSearch.find(app,game,()->{}).results.get(0);
        String memory=SaveHints.remember(hit);
        prefs.edit().putString(SaveHints.key(game),memory).putString("scope:"+game,GameLibrary.scope(hit)+":"+memory)
                .putString("auto:"+game,target.toString()).apply();
        String before=SaveBackup.fingerprint(app,prefs,game,target,()->{});
        long now=System.currentTimeMillis();
        String id=startSession(now-100000);
        prefs.edit().putString("playBase",before).apply();
        ShadowUsageStatsManager events=Shadows.shadowOf(app.getSystemService(android.app.usage.UsageStatsManager.class));
        events.addEvent("example.play",now-90000,1);
        events.addEvent("example.play",now-70000,2);
        java.nio.file.Files.write(file("game/save/one.sav").toPath(),new byte[]{1,2,3});
        PlayService service=Robolectric.buildService(PlayService.class).create().get();
        try {
            service.onStartCommand(new Intent().putExtra("session",id),0,1);
            Thread.sleep(500);
            assertEquals(0,file("out").list().length);
            java.nio.file.Files.write(file("game/save/one.sav").toPath(),new byte[]{7,8,9});
            waitSession(true);
            assertEquals(20000,prefs.getLong("played:"+game,0));
            assertEquals(prefs.getString("playResult",""),1,file("out").list().length);
            File backup=new File(file("out").listFiles()[0],"one.sav");
            assertArrayEquals(new byte[]{7,8,9},java.nio.file.Files.readAllBytes(backup.toPath()));
        } finally {service.onDestroy();}
    }

    @Test public void notificationEndAppliesOnlyToItsSession() throws Exception {
        long now=System.currentTimeMillis();
        String id=startSession(now-30000);
        ShadowUsageStatsManager events=Shadows.shadowOf(app.getSystemService(android.app.usage.UsageStatsManager.class));
        events.addEvent("example.play",now-20000,1);
        PlayService service=Robolectric.buildService(PlayService.class).create().get();
        try {
            service.onStartCommand(new Intent().putExtra("session",id),0,1);
            waitSession(false);
            Notification note=Shadows.shadowOf(service).getLastForegroundNotification();
            assertEquals("结束游玩",note.actions[0].title.toString());
            Intent end=Shadows.shadowOf(note.actions[0].actionIntent).getSavedIntent();
            assertEquals(id,end.getStringExtra("session"));
            service.onStartCommand(new Intent(end).putExtra("session","old"),0,2);
            assertTrue(prefs.contains("playing"));
            service.onStartCommand(end,0,3);
            waitSession(true);
            assertTrue(prefs.getLong("played:"+tree("game"),0)>=20000);
        } finally {service.onDestroy();}
    }

    @Test public void automaticBackupSkipsUnchangedAndWaitsForStableContents() throws Exception {
        fixture("game/save/one.sav");
        file("out").mkdirs();
        Uri game=tree("game"),target=tree("out");
        SaveSearch.Folder hit=SaveSearch.find(app,game,()->{}).results.get(0);
        String memory=SaveHints.remember(hit),scope=GameLibrary.scope(hit)+":"+memory;
        prefs.edit().putString(SaveHints.key(game),memory).putString("scope:"+game,scope)
                .putString("auto:"+game,target.toString()).apply();
        String before=SaveBackup.fingerprint(app,prefs,game,target,()->{});
        assertTrue(SaveBackup.changed(app,prefs,game,target,scope,before,()->{},1).contains("跳过"));
        assertEquals(0,file("out").list().length);
        java.nio.file.Files.write(file("game/save/one.sav").toPath(),new byte[]{1,2,3});
        try {
            SaveBackup.changed(app,prefs,game,target,"stale",before,()->{},1);
            fail("Accepted changed scope");
        } catch(IOException expected) {assertTrue(expected.getMessage().contains("设置已变化"));}
        assertEquals(0,file("out").list().length);
        assertTrue(SaveBackup.changed(app,prefs,game,target,scope,before,()->{},1).contains("已备份"));
        assertEquals(1,file("out").list().length);
        File backup=new File(file("out").listFiles()[0],"one.sav");
        assertArrayEquals(new byte[]{1,2,3},java.nio.file.Files.readAllBytes(backup.toPath()));
    }

    private void gameAction(int index) {
        search(app.getWindow().getDecorView(),"game").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(index);
    }
    private int choosePagePicture(View header,int code,String name,int width) throws Exception {
        TextView change=search(header,"更换图片");
        assertNotNull(change);
        assertTrue(change.performClick());
        Shadows.shadowOf(dialog()).clickOnItem(0);
        ShadowActivity.IntentForResult request=Shadows.shadowOf(app).getNextStartedActivityForResult();
        assertEquals(code,request.requestCode);
        assertEquals("image/*",request.intent.getType());
        android.graphics.Bitmap pic=android.graphics.Bitmap.createBitmap(width,18,android.graphics.Bitmap.Config.ARGB_8888);
        try(FileOutputStream image=new FileOutputStream(file(name))) {
            assertTrue(pic.compress(android.graphics.Bitmap.CompressFormat.PNG,100,image));
        }
        int cropped=width; // The default keeps the complete source and fits it at draw time.
        pick(code,doc(name));idle();applyCrop();
        assertTrue(file(name).delete());
        assertEquals(cropped,headerImage(header).getWidth());
        return cropped;
    }

    private android.graphics.Bitmap headerImage(View header) throws Exception {
        java.lang.reflect.Field image=NightHeader.class.getDeclaredField("image");
        image.setAccessible(true);
        return (android.graphics.Bitmap)image.get(header);
    }

    @Test public void pagePicturesPersistAndResetIndependently() throws Exception {
        File home=new File(app.getFilesDir(),"home-scene.png"),library=new File(app.getFilesDir(),"library-scene.png");
        int homeWidth=choosePagePicture((View)find("开始解压").getParent(),52,"home.png",24);
        assertTrue(home.isFile());
        find("游戏库").performClick();idle();
        View banner=(View)find("游戏资源库").getParent().getParent();
        int libraryWidth=choosePagePicture(banner,53,"shelf.png",36);
        byte[] copy=java.nio.file.Files.readAllBytes(library.toPath());
        pick(53,Uri.parse("file:///invalid"));idle();
        assertArrayEquals(copy,java.nio.file.Files.readAllBytes(library.toPath()));
        find("首页").performClick();
        app.redraw();idle();
        View top=(View)find("开始解压").getParent();
        assertEquals(homeWidth,headerImage(top).getWidth());
        search(top,"更换图片").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(1);idle();
        assertFalse(home.exists());
        assertTrue(library.exists());
        find("游戏库").performClick();idle();
        banner=(View)find("游戏资源库").getParent().getParent();
        assertEquals(libraryWidth,headerImage(banner).getWidth());
        search(banner,"更换图片").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(1);idle();
        assertFalse(library.exists());
    }

    private void applyCrop() throws Exception {
        assertTrue(dialog().isShowing());
        assertEquals("应用图片",dialog().getButton(-1).getText().toString());
        dialog().getButton(-1).performClick();
        idle();
        idle();
    }

    private static void cropDrag(PictureCrop crop,float x,float y,float endX,float endY) {
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}) {
            boolean down=action==MotionEvent.ACTION_DOWN;
            MotionEvent e=MotionEvent.obtain(0,down?0:25,action,down?x:endX,down?y:endY,0);
            try {assertTrue(crop.onTouchEvent(e));} finally {e.recycle();}
        }
    }

    private void pinchEvent(PictureCrop crop,int action,long time,float x1,float x2,float y) {
        MotionEvent.PointerProperties[] pointers=new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] coords=new MotionEvent.PointerCoords[2];
        for(int n=0;n<2;n++) {
            pointers[n]=new MotionEvent.PointerProperties();
            pointers[n].id=n;
            pointers[n].toolType=MotionEvent.TOOL_TYPE_FINGER;
            coords[n]=new MotionEvent.PointerCoords();
            coords[n].x=n==0?x1:x2;
            coords[n].y=y;
            coords[n].pressure=1;
        }
        MotionEvent e=MotionEvent.obtain(0,time,action,2,pointers,coords,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
        try {assertTrue(crop.onTouchEvent(e));} finally {e.recycle();}
    }

    @Test public void eachEdgeIsIndependentAndPinchingKeepsFrameFixed() {
        android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(600,600,android.graphics.Bitmap.Config.ARGB_8888);
        PictureCrop c=new PictureCrop(app,b,1f);
        c.layout(0,0,720,720);
        android.graphics.RectF f=c.frame();
        cropDrag(c,f.left,f.centerY(),f.left+73,f.centerY()+26);
        f.left+=73;
        assertCropBox(f,c.frame());
        cropDrag(c,f.centerX(),f.top,f.centerX()-35,f.top+54);
        f.top+=54;
        assertCropBox(f,c.frame());
        cropDrag(c,f.right,f.centerY(),f.right-45,f.centerY()-30);
        f.right-=45;
        assertCropBox(f,c.frame());
        cropDrag(c,f.centerX(),f.bottom,f.centerX()+20,f.bottom-117);
        f.bottom-=117;
        assertCropBox(f,c.frame());
        cropDrag(c,f.left,f.top,f.left+21,f.top+63);
        f.left+=21;f.top+=63;
        assertCropBox(f,c.frame());
        android.graphics.RectF old=c.region();
        assertTrue(Math.abs(old.width()-old.height())>20);
        float x=f.centerX(),y=f.centerY();
        MotionEvent down=MotionEvent.obtain(0,0,MotionEvent.ACTION_DOWN,x-50,y,0);
        c.onTouchEvent(down);down.recycle();
        pinchEvent(c,MotionEvent.ACTION_POINTER_DOWN|256,10,x-50,x+50,y);
        pinchEvent(c,MotionEvent.ACTION_MOVE,20,x-100,x+100,y);
        assertCropBox(f,c.frame());
        assertEquals(old.width()/2,c.region().width(),.01f);
        assertEquals(old.centerX(),c.region().centerX(),.01f);
        pinchEvent(c,MotionEvent.ACTION_MOVE,30,x-70,x+70,y);
        assertEquals(old.width()/1.4f,c.region().width(),.01f);
        pinchEvent(c,MotionEvent.ACTION_POINTER_UP|256,40,x-70,x+70,y);
        for(int a:new int[]{MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}) {
            MotionEvent e=MotionEvent.obtain(0,50,a,x+55,y+10,0);
            c.onTouchEvent(e);e.recycle();
        }
        assertCropBox(f,c.frame());
        assertEquals(old.width()/1.4f,c.region().width(),.01f);
        cropDrag(c,f.left,f.centerY(),f.right+200,f.centerY());
        assertTrue(c.frame().width()>0);
        assertEquals(f.right,c.frame().right,.01f);
    }

    private static void assertCropBox(android.graphics.RectF expected,android.graphics.RectF actual) {
        assertEquals(expected.left,actual.left,.01f);
        assertEquals(expected.top,actual.top,.01f);
        assertEquals(expected.right,actual.right,.01f);
        assertEquals(expected.bottom,actual.bottom,.01f);
    }

    @Test public void selectionCanMoveResizeAndIncludeTheWholePicture() {
        android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(400,800,android.graphics.Bitmap.Config.ARGB_8888);
        PictureCrop crop=new PictureCrop(app,b,2f);
        crop.layout(0,0,600,860);
        android.graphics.RectF f=crop.frame();
        cropDrag(crop,f.centerX(),f.centerY(),f.centerX(),f.centerY()-70);
        assertTrue(crop.region().top<250);
        f=crop.frame();
        float left=crop.region().left,top=crop.region().top;
        cropDrag(crop,f.right,f.bottom,f.centerX(),f.centerY());
        assertEquals(200,crop.region().width(),.1f);
        assertEquals(top,crop.region().top,.1f);
        assertEquals(left,crop.region().left,.1f);
        f=crop.frame();
        cropDrag(crop,f.left,f.bottom+90,f.right,f.bottom+90+f.height());
        assertTrue(crop.region().top>top+100);
        crop.center(true);
        assertEquals(new android.graphics.RectF(-600,0,1000,800),crop.region());
        f=crop.frame();
        cropDrag(crop,f.centerX(),f.centerY(),f.centerX()+30,f.centerY());
        assertTrue(crop.region().left < -600);
        crop.setZoom(1);
        assertEquals(8000,crop.region().width(),.1f);
        android.graphics.Bitmap saved=PictureCrop.result(b,crop.region(),2f);
        assertEquals(1600,saved.getWidth());
        assertEquals(800,saved.getHeight());
        crop.setZoom(900);
        assertEquals(50,crop.region().width(),.1f);
        crop.center(false);
        assertEquals(new android.graphics.RectF(0,300,400,500),crop.region());
    }

    @Test public void webpAllowedInArchiveAndArtwork() throws Exception {
        assertTrue(FilePreview.picture("封面.WeBp"));
        assertTrue(FilePreview.supported("poster.webp"));
        assertFalse(FilePreview.picture("cover.webp.exe"));
        byte[] bytes=Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA");
        try(FileOutputStream image=new FileOutputStream(file("cover.webp"))){image.write(bytes);}
        pick(42,doc("cover.webp"));idle();
        applyCrop();
        assertTrue(new File(app.getFilesDir(),prefs.getString("wall","missing")).isFile());
    }

    private View artControl(View v,String label) {
        if(label.equals(v.getContentDescription()))return v;
        if(v instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++) {
                View child=artControl(group.getChildAt(i),label);
                if(child!=null)return child;
            }
        }
        return null;
    }
    @Test public void displayStyleIsLocalAndOnlyAppliedOnConfirm() throws Exception {
        android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(48,90,android.graphics.Bitmap.Config.ARGB_8888);
        try(FileOutputStream out=new FileOutputStream(file("style.png"))) {
            assertTrue(b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out));
        }
        pick(52,doc("style.png"));idle();
        View body=dialog().getWindow().getDecorView();
        Spinner mode=(Spinner)artControl(body,"显示模式");
        assertEquals(4,mode.getCount());
        assertEquals(0,mode.getSelectedItemPosition());
        CheckBox soft=(CheckBox)search(body,"边缘柔化");
        assertTrue(soft.isChecked());
        SeekBar blur=(SeekBar)artControl(body,"模糊程度");
        SeekBar light=(SeekBar)artControl(body,"背景亮度");
        blur.setProgress(32);light.setProgress(87);
        soft.performClick();
        mode.setSelection(2);
        idle();
        assertNotNull(artControl(body,"图片显示效果"));
        applyCrop();
        String home=prefs.getString("style:home","");
        assertTrue(home,home.startsWith("2|32|87|0|"));
        pick(53,doc("style.png"));idle();applyCrop();
        assertTrue(prefs.getString("style:library","").startsWith("0|55|72|1|"));
        View top=(View)find("开始解压").getParent();
        search(top,"更换图片").performClick();
        Shadows.shadowOf(dialog()).clickOnItem(2);idle();
        mode=(Spinner)artControl(dialog().getWindow().getDecorView(),"显示模式");
        assertEquals(2,mode.getSelectedItemPosition());
        mode.setSelection(1);
        dialog().getButton(-2).performClick();idle();
        assertEquals(home,prefs.getString("style:home",""));
        pick(42,doc("style.png"));idle();applyCrop();
        assertTrue(prefs.getString("style:wall","").startsWith("0|55|72|1|"));
        assertEquals(home,prefs.getString("style:home",""));
    }

    @Test public void artStyleFramingAndLegacyBounds() {
        android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(80,60,android.graphics.Bitmap.Config.ARGB_8888);
        int[] row=new int[80];
        Arrays.fill(row,0xff0a0b0f);
        Arrays.fill(row,10,70,0xfff08080);
        for(int y=0;y<60;y++)b.setPixels(row,0,80,0,y,80,1);
        assertEquals(60,PictureStyle.legacy(b).getWidth());
        b.setPixel(3,4,0xff000000);
        assertEquals(80,PictureStyle.legacy(b).getWidth());
        PictureStyle s=PictureStyle.parse("invalid");
        assertTrue(s.soft);assertEquals(0,s.mode);
        android.graphics.RectF r=new android.graphics.RectF(-10,0,90,60);
        android.graphics.Bitmap clean=s.selection(b,r);
        assertEquals(80,clean.getWidth());
        assertCropBox(r,PictureStyle.parse(s.encode()).region(clean));
        for(int i=0;i<4;i++) {
            s.mode=i;
            s.paint(new android.graphics.Canvas(b),clean,r,new android.graphics.RectF(0,0,80,60));
        }
    }

    @Test public void adjustmentBoundsAndCancellation() throws Exception {
        assertEquals(new android.graphics.RectF(600,0,800,200),PictureCrop.crop(800,400,1f,2f,4f,-1f));
        assertEquals(new android.graphics.RectF(0,300,400,500),PictureCrop.crop(400,800,2f,1f,.5f,.5f));
        android.graphics.Bitmap pic=android.graphics.Bitmap.createBitmap(240,180,android.graphics.Bitmap.Config.ARGB_8888);
        try(FileOutputStream image=new FileOutputStream(file("crop.png"))) {
            assertTrue(pic.compress(android.graphics.Bitmap.CompressFormat.PNG,100,image));
        }
        pick(42,doc("crop.png"));idle();
        dialog().getButton(-2).performClick();idle();
        assertFalse(prefs.contains("wall"));
        pick(42,doc("crop.png"));idle();
        applyCrop();
        String kept=prefs.getString("wall","");
        assertTrue(new File(app.getFilesDir(),kept).isFile());
        pick(42,doc("crop.png"));idle();
        dialog().getButton(-2).performClick();idle();
        assertEquals(kept,prefs.getString("wall",""));
        assertTrue(file("crop.png").delete());
        app.redraw();idle();
        FrameLayout container=(FrameLayout)field("stage");
        assertNotNull(((ImageView)container.getChildAt(0)).getDrawable());
    }

    @Test public void taskButtonsAreHiddenWhenIdle() throws Exception {
        find("任务中心").performClick();
        assertFalse(find("暂停任务").isShown());
        assertFalse(find("取消任务").isShown());
        assertFalse(((View)field("taskProgress")).isShown());
        app.beginTransfer("控制测试",task->{
            for(int n=0;n<200;n++){ task.check();Thread.sleep(5); }
            return ()->{};
        });
        assertTrue(find("暂停任务").isShown());
        assertTrue(find("取消任务").isShown());
        find("暂停任务").performClick();
        assertTrue(find("继续任务").isShown());
        find("取消任务").performClick();
        idle();
        assertTrue(status().getText().toString().contains("已取消"));
        assertFalse(find("暂停任务").isShown());
        assertFalse(find("取消任务").isShown());
    }

    @Test public void imagesAndIndex() throws Exception {
        file("game").mkdir();
        java.nio.file.Files.write(file("game/data").toPath(),new byte[]{3,4});
        android.graphics.Bitmap pic=android.graphics.Bitmap.createBitmap(24,18,android.graphics.Bitmap.Config.ARGB_8888);
        try(FileOutputStream image=new FileOutputStream(file("sample.png"))) {
            assertTrue(pic.compress(android.graphics.Bitmap.CompressFormat.PNG,100,image));
        }
        pick(42,doc("sample.png"));idle();applyCrop();
        FrameLayout container=(FrameLayout)field("stage");
        assertTrue(container.getChildAt(0) instanceof ImageView);
        assertNotNull(((ImageView)container.getChildAt(0)).getDrawable());
        pick(40,tree("game"));idle();
        gameAction(1);pick(41,doc("sample.png"));idle();applyCrop();
        ViewGroup row=(ViewGroup)search(app.getWindow().getDecorView(),"game").getParent();
        assertTrue(((ImageView)row.getChildAt(0)).getDrawable().getIntrinsicWidth()>0);
        assertTrue(prefs.getString("art:"+tree("game"),"").startsWith("art-"));
        gameAction(10);idle();
        Spinner mode=(Spinner)artControl(dialog().getWindow().getDecorView(),"显示模式");
        mode.setSelection(3);applyCrop();
        assertTrue(prefs.getString("style:art:"+tree("game"),"").startsWith("3|"));
        assertTrue(prefs.getString("style:wall","").startsWith("0|"));
        gameAction(3);
        dialog().getButton(-1).performClick();idle();
        assertTrue(status().getText().toString(),Shadows.shadowOf(dialog()).getMessage().toString().contains("已保存 1"));
        dialog().dismiss();
        java.nio.file.Files.write(file("game/data").toPath(),new byte[]{1,2});
        find("游戏库").performClick();
        gameAction(4);idle();
        assertTrue(Shadows.shadowOf(dialog()).getMessage().toString().contains("变化 1"));
        dialog().dismiss();
        find("游戏库").performClick();gameAction(2);
        assertTrue(file("game/data").exists());
        assertTrue(prefs.getStringSet("games",Collections.emptySet()).isEmpty());
        dialog().dismiss();
    }
    @Test public void volumeCancelAndFailure() throws Exception {
        file("vol").mkdir();
        java.nio.file.Files.write(file("x.mp4").toPath(),new byte[65537]);
        int[] calls={0};
        try {
            AndroidFiles.splitVideo(app,doc("x.mp4"),tree("vol"),4000,()->{
                if(++calls[0]==4)throw new InterruptedIOException();
            });
            fail("cancel ignored");
        } catch(InterruptedIOException expected){}
        assertEquals(0,file("vol").list().length);
        assertEquals(65537,file("x.mp4").length());
        assertEquals(0,AndroidFiles.splitVideo(app,doc("x.mp4"),tree("vol"),65537,()->{}));
        assertEquals(0,file("vol").list().length);
    }
    @Test public void bigWindowsVideo() throws Exception {
        String folder=System.getProperty("video.case");
        Assume.assumeNotNull(folder);
        File[] parts=new File(folder).listFiles(f->f.getName().matches(".*[.]mp4[.]00[12]"));
        assertEquals(2,parts.length);
        List<Uri> files=new ArrayList<>();
        List<String> names=new ArrayList<>();
        for(File f:parts) {
            java.nio.file.Files.copy(f.toPath(),file(f.getName()).toPath());
            files.add(doc(f.getName())); names.add(f.getName());
        }
        try (AndroidFiles.ArchiveInput joined=AndroidFiles.openVolumes(app,files,new VolumeSet(names),()->{})){
            assertEquals(101L*1024*1024,joined.inspect("fixture",()->{}).total);
            assertEquals(1,joined.verifyAll("fixture",p->{},()->{}));
        }
    }
}
