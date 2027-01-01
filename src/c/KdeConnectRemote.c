#include <pebble.h>
#include "message_keys.auto.h"

#define MSG_EMPTY   0
#define MSG_BEGIN   1
#define MSG_COMMAND 2
#define MSG_END     3
#define MSG_SELECT  4
#define MSG_REFRESH 5

#define MAX_COMMANDS 100
#define COMMAND_NAME_LENGTH 80

static Window *s_main_window;
static MenuLayer *s_menu_layer;
static Layer *s_header_layer;

#define HEADER_HEIGHT 32
#define ROW_HEIGHT 50
#define TEXT_INSET 12

static void header_draw(Layer *layer, GContext *ctx) {
  GRect bounds = layer_get_bounds(layer);
  time_t now = time(NULL);
  struct tm *t = localtime(&now);
  char buffer[16];
  if (clock_is_24h_style()) {
    strftime(buffer, sizeof(buffer), "%H:%M", t);
  } else {
    strftime(buffer, sizeof(buffer), "%I:%M %p", t);
    if (buffer[0] == '0') memmove(buffer, buffer + 1, strlen(buffer));
  }
  graphics_context_set_fill_color(ctx, GColorBlack);
  graphics_fill_rect(ctx, bounds, 0, GCornerNone);
  graphics_context_set_text_color(ctx, GColorWhite);
  graphics_draw_text(ctx, buffer, fonts_get_system_font(FONT_KEY_GOTHIC_24_BOLD),
                     GRect(0, 1, bounds.size.w, HEADER_HEIGHT - 1),
                     GTextOverflowModeFill, GTextAlignmentCenter, NULL);
  graphics_context_set_stroke_color(ctx, GColorLightGray);
  graphics_draw_line(ctx, GPoint(0, bounds.size.h - 1),
                     GPoint(bounds.size.w - 1, bounds.size.h - 1));
}

static void tick_handler(struct tm *tick_time, TimeUnits units_changed) {
  if (s_header_layer) layer_mark_dirty(s_header_layer);
}

static int16_t menu_row_height(MenuLayer *menu_layer, MenuIndex *index,
                               void *context) {
  return ROW_HEIGHT;
}

static char s_commands[MAX_COMMANDS][COMMAND_NAME_LENGTH + 1];
static int s_command_count = 0;
static bool s_receiving = false;

static void menu_draw_row(GContext *ctx, const Layer *cell_layer,
                          MenuIndex *cell_index, void *callback_context) {
  if (cell_index->row >= s_command_count) {
    return;
  }

  GRect bounds = layer_get_bounds(cell_layer);
  graphics_context_set_text_color(
      ctx, menu_cell_layer_is_highlighted(cell_layer) ? GColorWhite : GColorBlack);
  graphics_draw_text(ctx, s_commands[cell_index->row],
                     fonts_get_system_font(FONT_KEY_GOTHIC_28_BOLD),
                     GRect(TEXT_INSET, 2, bounds.size.w - TEXT_INSET - 5,
                           bounds.size.h - 4),
                     GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
  graphics_context_set_stroke_color(ctx, GColorLightGray);
  graphics_draw_line(ctx, GPoint(0, bounds.size.h - 1),
                     GPoint(bounds.size.w - 1, bounds.size.h - 1));
}

static uint16_t menu_get_num_rows(MenuLayer *menu_layer,
                                 uint16_t section_index,
                                 void *callback_context) {
  return s_command_count;
}

static void send_selection(int index) {
  DictionaryIterator *iter;

  if (app_message_outbox_begin(&iter) != APP_MSG_OK) {
    return;
  }

  dict_write_int32(iter, MESSAGE_KEY_type, MSG_SELECT);
  dict_write_int32(iter, MESSAGE_KEY_index, index);

  dict_write_end(iter);
  app_message_outbox_send();
}

static void menu_select(MenuLayer *menu_layer, MenuIndex *cell_index,
                        void *callback_context) {
  // The Android bridge clears and rebuilds the list between BEGIN and END.
  // Ignore clicks during that window so a partial list cannot select a
  // different command than the one the user originally saw.
  if (!s_receiving && cell_index->row < s_command_count) {
    send_selection(cell_index->row);
  }
}

static void inbox_received(DictionaryIterator *iter, void *context) {
  Tuple *type_tuple = dict_find(iter, MESSAGE_KEY_type);
  if (!type_tuple) {
    return;
  }

  int type = type_tuple->value->int32;

  if (type == MSG_EMPTY) {
    s_command_count = 0;
    s_receiving = false;
  } else if (type == MSG_BEGIN) {
    s_command_count = 0;
    s_receiving = true;
  } else if (type == MSG_COMMAND && s_receiving) {
    Tuple *index_tuple = dict_find(iter, MESSAGE_KEY_index);
    Tuple *name_tuple = dict_find(iter, MESSAGE_KEY_name);

    if (index_tuple && name_tuple) {
      int index = index_tuple->value->int32;

      if (index >= 0 && index < MAX_COMMANDS) {
        snprintf(s_commands[index], sizeof(s_commands[index]),
                 "%s", name_tuple->value->cstring);

        if (index >= s_command_count) {
          s_command_count = index + 1;
        }
      }
    }
  } else if (type == MSG_END) {
    s_receiving = false;
  }

  if (s_menu_layer) {
    menu_layer_reload_data(s_menu_layer);
  }
}

static void request_refresh(void) {
  DictionaryIterator *iter;
  if (app_message_outbox_begin(&iter) != APP_MSG_OK) {
    APP_LOG(APP_LOG_LEVEL_ERROR, "Unable to begin refresh request");
    return;
  }

  dict_write_int32(iter, MESSAGE_KEY_type, MSG_REFRESH);
  dict_write_end(iter);
  AppMessageResult result = app_message_outbox_send();
  if (result != APP_MSG_OK) {
    APP_LOG(APP_LOG_LEVEL_ERROR, "Refresh request failed: %d", result);
  }
}

static void inbox_dropped(AppMessageResult reason, void *context) {
  APP_LOG(APP_LOG_LEVEL_ERROR, "Inbox dropped: %d", reason);
  // The Android side may already have advanced its selection map even
  // if this watch missed BEGIN. Clear every visible row to prevent an old
  // menu index from selecting a new command, then request a full snapshot.
  s_command_count = 0;
  s_receiving = false;
  if (s_menu_layer) {
    menu_layer_reload_data(s_menu_layer);
  }
  request_refresh();
}

static void outbox_failed(DictionaryIterator *iter,
                          AppMessageResult reason, void *context) {
  APP_LOG(APP_LOG_LEVEL_ERROR, "Outbox failed: %d", reason);
}

static void main_window_load(Window *window) {
  Layer *window_layer = window_get_root_layer(window);
  GRect bounds = layer_get_bounds(window_layer);

  s_header_layer = layer_create(GRect(0, 0, bounds.size.w, HEADER_HEIGHT));
  layer_set_update_proc(s_header_layer, header_draw);
  layer_add_child(window_layer, s_header_layer);
  s_menu_layer = menu_layer_create(GRect(0, HEADER_HEIGHT, bounds.size.w,
                                         bounds.size.h - HEADER_HEIGHT));
  menu_layer_set_callbacks(s_menu_layer, NULL, (MenuLayerCallbacks) {
    .get_num_rows = menu_get_num_rows,
    .draw_row = menu_draw_row,
    .get_cell_height = menu_row_height,
    .select_click = menu_select
  });

  menu_layer_set_click_config_onto_window(s_menu_layer, window);
  layer_add_child(window_layer, menu_layer_get_layer(s_menu_layer));
}

static void main_window_unload(Window *window) {
  menu_layer_destroy(s_menu_layer);
  s_menu_layer = NULL;
  layer_destroy(s_header_layer);
  s_header_layer = NULL;
}

static void init(void) {
  s_main_window = window_create();

  window_set_window_handlers(s_main_window, (WindowHandlers) {
    .load = main_window_load,
    .unload = main_window_unload
  });

  window_stack_push(s_main_window, true);

  app_message_register_inbox_received(inbox_received);
  app_message_register_inbox_dropped(inbox_dropped);
  app_message_register_outbox_failed(outbox_failed);

  tick_timer_service_subscribe(MINUTE_UNIT, tick_handler);
  app_message_open(256, 64);
}

static void deinit(void) {
  tick_timer_service_unsubscribe();
  window_destroy(s_main_window);
}

int main(void) {
  init();
  app_event_loop();
  deinit();
}
