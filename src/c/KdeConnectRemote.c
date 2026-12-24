#include <pebble.h>
#include "message_keys.auto.h"

#define MSG_EMPTY   0
#define MSG_BEGIN   1
#define MSG_COMMAND 2
#define MSG_END     3
#define MSG_SELECT  4

#define MAX_COMMANDS 100
#define COMMAND_NAME_LENGTH 80

static Window *s_main_window;
static MenuLayer *s_menu_layer;

static char s_commands[MAX_COMMANDS][COMMAND_NAME_LENGTH + 1];
static int s_command_count = 0;
static bool s_receiving = false;

static void menu_draw_row(GContext *ctx, const Layer *cell_layer,
                          MenuIndex *cell_index, void *callback_context) {
  if (cell_index->row >= s_command_count) {
    return;
  }

  menu_cell_basic_draw(ctx, cell_layer,
                       s_commands[cell_index->row],
                       NULL, NULL);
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
  if (cell_index->row < s_command_count) {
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

static void inbox_dropped(AppMessageResult reason, void *context) {
  APP_LOG(APP_LOG_LEVEL_ERROR, "Inbox dropped: %d", reason);
}

static void outbox_failed(DictionaryIterator *iter,
                          AppMessageResult reason, void *context) {
  APP_LOG(APP_LOG_LEVEL_ERROR, "Outbox failed: %d", reason);
}

static void main_window_load(Window *window) {
  Layer *window_layer = window_get_root_layer(window);
  GRect bounds = layer_get_bounds(window_layer);

  s_menu_layer = menu_layer_create(bounds);
  menu_layer_set_callbacks(s_menu_layer, NULL, (MenuLayerCallbacks) {
    .get_num_rows = menu_get_num_rows,
    .draw_row = menu_draw_row,
    .select_click = menu_select
  });

  menu_layer_set_click_config_onto_window(s_menu_layer, window);
  layer_add_child(window_layer, menu_layer_get_layer(s_menu_layer));
}

static void main_window_unload(Window *window) {
  menu_layer_destroy(s_menu_layer);
  s_menu_layer = NULL;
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

  app_message_open(256, 64);
}

static void deinit(void) {
  window_destroy(s_main_window);
}

int main(void) {
  init();
  app_event_loop();
  deinit();
}
