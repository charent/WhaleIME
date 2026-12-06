/**
 * This file is part of pinyin4j (http://sourceforge.net/projects/pinyin4j/) and distributed under
 * GNU GENERAL PUBLIC LICENSE (GPL).
 * 
 * pinyin4j is free software; you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation; either version 2 of the
 * License, or (at your option) any later version.
 * 
 * pinyin4j is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
 * even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License along with pinyin4j.
 */

package com.whale.ime.vendor.pinyin4j;

import android.content.res.AssetManager;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * 资源读取入口。表文件在 host 的 assets/pinyindb/ 下，
 * 由宿主在启动时通过 {@link PinyinHelper#init(AssetManager)} 注入，
 * 本包不允许直接依赖宿主代码。
 *
 * 本地改动（相对上游 pinyin4j）：
 * - 上游从 classpath 读 resource，这里改为读 AssetManager；
 * - 新增 [initFromClasspath]：没有 AssetManager 时回退到 classpath，仅供 JVM 单元测试
 *   （`ime-vendor/src/test` 的 test.resources 指向 ime-native/assets）。生产路径不走这里。
 */
class ResourceHelper {

  private static volatile AssetManager sAssets;

  static void init(AssetManager assets) {
    sAssets = assets;
  }

  /**
   * 单元测试专用：清掉 AssetManager，改为从 classpath 读表。
   *
   * 注意 {@link ChineseToPinyinResource} 是静态 holder 单例，第一次构造时就定了数据源，
   * 所以本方法必须在任何 PinyinHelper 调用之前执行（测试里放在 @BeforeClass）。
   */
  static void initFromClasspath() {
    sAssets = null;
  }

  /**
   * @param resourceName
   * @return resource (mainly file in file system or file in compressed
   *         package) as BufferedInputStream
   */
  static BufferedInputStream getResourceInputStream(String resourceName) throws IOException {
    AssetManager assets = sAssets;
    if (assets != null) {
      return new BufferedInputStream(assets.open(resourceName));
    }
    InputStream fromClasspath = ResourceHelper.class.getClassLoader().getResourceAsStream(resourceName);
    if (fromClasspath == null) {
      throw new IllegalStateException(
          "pinyin4j 未初始化：请在任何 PinyinHelper 调用之前执行 "
              + "PinyinHelper.init(Launcher.instance.context.assets)（单元测试用 initFromClasspath）");
    }
    return new BufferedInputStream(fromClasspath);
  }
}
